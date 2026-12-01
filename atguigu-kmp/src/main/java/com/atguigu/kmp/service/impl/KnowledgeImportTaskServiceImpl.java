package com.atguigu.kmp.service.impl;

import com.alibaba.fastjson2.JSON;
import com.atguigu.kmp.config.KmpConfig;
import com.atguigu.kmp.constant.KnowledgeImportConstants;
import com.atguigu.kmp.dto.ExternalKnowledgeTaskStatus;
import com.atguigu.kmp.entity.KnowledgeImportTask;
import com.atguigu.kmp.mapper.KnowledgeImportTaskMapper;
import com.atguigu.kmp.service.KnowledgeImportTaskService;
import com.atguigu.kmp.service.KnowledgeUnitService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ISysUserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * 知识导入任务表 服务实现类
 * </p>
 *
 * @author atguigu
 * @since 2026-10-14
 */
@Slf4j
@Service
public class KnowledgeImportTaskServiceImpl extends ServiceImpl<KnowledgeImportTaskMapper, KnowledgeImportTask> implements KnowledgeImportTaskService {

    @Autowired
    private ISysUserService sysUserService;

    @Autowired
    private KmpConfig kmpConfig;

    @Autowired
    private KnowledgeUnitService knowledgeUnitService;

    @Autowired
    @Qualifier("knowledgeSystemRestClient")
    private RestClient restClient;

    /**
     * {@inheritDoc}
     */
    @Override
    public IPage<KnowledgeImportTask> pageImportTasks(Page<KnowledgeImportTask> page) {
        log.info("开始查询知识导入任务");
        LambdaQueryWrapper<KnowledgeImportTask> wrapper = new LambdaQueryWrapper<KnowledgeImportTask>()
                .orderByDesc(KnowledgeImportTask::getCreateTime)
                .orderByDesc(KnowledgeImportTask::getId);

        //执行查询
        IPage<KnowledgeImportTask> result = this.page(page, wrapper);

        //补充用户昵称
        this.fillCreateUserNames(result.getRecords());
        return result;
    }


    /**
     * 批量补充当前页创建人名称，避免同一用户被重复查询。
     */
    private void fillCreateUserNames(List<KnowledgeImportTask> taskList) {
        Map<Long, String> userNameMap = new HashMap<>();
        for (KnowledgeImportTask task : taskList) {
            Long createUserId = task.getCreateUserId();
            if (!userNameMap.containsKey(createUserId)) {
                SysUser user = sysUserService.selectUserById(createUserId);
                userNameMap.put(createUserId, user.getNickName());
            }
            task.setCreateUserName(userNameMap.get(createUserId));
        }
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long initImportTask(KnowledgeImportTask task, Long userId)
    {
        log.info("开始初始化知识导入任务");

        // 初始化接口只接受文件名和知识组，其余字段全部由平台重置，防止客户端越权赋值。
        // 这样做是在划安全边界：调用方可以说明“文件叫什么、放进哪个组”，但不能伪造任务 ID、处理状态、创建人和完成时间。
        LocalDateTime now = LocalDateTime.now();
        task.setId(null);
        task.setKnowledgeUnitId(null);
        task.setExternalTaskId(null);
        task.setTaskStatus(KnowledgeImportConstants.TASK_STATUS_PENDING);
        task.setTaskInfo(null);
        task.setFailureReason(null);
        task.setFinishTime(null);
        task.setDurationMs(null);
        task.setCreateUserId(userId);
        task.setCreateTime(now);
        task.setUpdateUserId(null);
        task.setUpdateTime(null);
        task.setIsDeleted(0);
        task.setCreateUserName(null);
        save(task);
        return task.getId();
    }


    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeImportTask bindExternalTask(Long id, String externalTaskId, Long userId)
    {
        log.info("开始绑定外部知识导入任务，taskId={}，externalTaskId={}", id, externalTaskId);

        LocalDateTime now = LocalDateTime.now();
        boolean updated = lambdaUpdate()
                .eq(KnowledgeImportTask::getId, id)
                .eq(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_PENDING)
                .isNull(KnowledgeImportTask::getExternalTaskId)
                .set(KnowledgeImportTask::getExternalTaskId, externalTaskId)
                .set(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_PROCESSING)
                .set(KnowledgeImportTask::getUpdateUserId, userId)
                .set(KnowledgeImportTask::getUpdateTime, now)
                .update();
        if (!updated)
        {
            throw new ServiceException("当前状态不允许绑定外部任务");
        }
        return this.getById(id);
    }

    /** {@inheritDoc} */
    @Override
    public void pollProcessingTasks()
    {
        List<KnowledgeImportTask> processingTaskList = this.lambdaQuery()
                // 查询 处理中 状态的任务
                .eq(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_PROCESSING)
                .isNotNull(KnowledgeImportTask::getExternalTaskId)
                .orderByAsc(KnowledgeImportTask::getUpdateTime)
                .orderByAsc(KnowledgeImportTask::getId)
                .last("LIMIT " + kmpConfig.getKnowledgeImportBatchSize())
                .list();
        log.info("开始轮询知识导入任务");
        for (KnowledgeImportTask processingTask : processingTaskList)
        {
            this.processingTask(processingTask);
        }
        log.info("完成轮询知识导入任务");
    }

    /**
     * 根据查询文件上传状态更新任务状态，并创建知识单元。
     * @param processingTask
     */

    @Transactional(rollbackFor = Exception.class) // @Transactional 不能用于private方法上，因此设置为protected
    protected void processingTask(KnowledgeImportTask processingTask)
    {
        String externalTaskId = processingTask.getExternalTaskId();
        ExternalKnowledgeTaskStatus externalStatus = null;

        try
        {
            log.info("开始查询外部知识库任务状态，externalTaskId={}", externalTaskId);
            // Java Client 只做一件事：按任务编号查询掌柜智库上传任务的执行状态。
            externalStatus = restClient.get()
                    .uri("/status/{taskId}", externalTaskId)
                    .retrieve()
                    .body(ExternalKnowledgeTaskStatus.class);

            // 将外部状态映射为平台状态。
            Integer targetStatus = switch (externalStatus.getStatus())
            {
                case "processing" -> KnowledgeImportConstants.TASK_STATUS_PROCESSING;
                case "completed" -> KnowledgeImportConstants.TASK_STATUS_SUCCESS;
                case "failed" -> KnowledgeImportConstants.TASK_STATUS_FAILED;
                // 未知状态按处理中兜底。
                default -> KnowledgeImportConstants.TASK_STATUS_PROCESSING;
            };

            LocalDateTime now = LocalDateTime.now();

            // 判断外部任务是否已完成
            if (KnowledgeImportConstants.TASK_STATUS_SUCCESS.equals(targetStatus))
            {

                // 创建知识单元
                Long knowledgeUnitId = knowledgeUnitService.createFromCompletedImport(processingTask, externalStatus);

                // 修改任务状态为成功。
                LambdaUpdateWrapper<KnowledgeImportTask> taskUpdate = new LambdaUpdateWrapper<KnowledgeImportTask>()
                        .eq(KnowledgeImportTask::getId, processingTask.getId())
                        .eq(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_PROCESSING)
                        .isNull(KnowledgeImportTask::getKnowledgeUnitId)
                        .set(KnowledgeImportTask::getKnowledgeUnitId, knowledgeUnitId)
                        .set(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_SUCCESS)
                        .set(KnowledgeImportTask::getTaskInfo, JSON.toJSONString(externalStatus))
                        .set(KnowledgeImportTask::getFailureReason, null)
                        .set(KnowledgeImportTask::getFinishTime, now)
                        .set(KnowledgeImportTask::getUpdateTime, now)
                        .set(KnowledgeImportTask::getDurationMs, Duration.between(processingTask.getCreateTime(), now).toMillis());

                this.update(taskUpdate);

            }
            else
            {
                // 修改任务状态
                LambdaUpdateWrapper<KnowledgeImportTask> updateWrapper = new LambdaUpdateWrapper<KnowledgeImportTask>()
                        .eq(KnowledgeImportTask::getId, processingTask.getId())
                        .eq(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_PROCESSING)
                        .set(KnowledgeImportTask::getTaskStatus, targetStatus)
                        .set(KnowledgeImportTask::getTaskInfo, JSON.toJSONString(externalStatus))
                        .set(KnowledgeImportTask::getFailureReason, null)
                        .set(KnowledgeImportTask::getUpdateTime, now);

                // 判断是否是失败状态（最终状态）
                if (KnowledgeImportConstants.TASK_STATUS_FAILED.equals(targetStatus))
                {
                    updateWrapper
                            .set(KnowledgeImportTask::getFinishTime, now) //任务结束时间
                            .set(KnowledgeImportTask::getDurationMs, Duration.between(processingTask.getCreateTime(), now).toMillis()); //耗时
                }

                // 执行更新
                this.update(updateWrapper);
            }
        }
        catch (Exception e)
        {
            log.error("处理知识导入任务异常，externalTaskId={}", externalTaskId, e);
            this.markImportTaskFailed(processingTask, externalStatus, "处理知识导入任务异常");
        }
    }

    /**
     * 出现异常时修改任务状态为失败
     * @param task
     * @param externalStatus
     * @param failureReason
     */
    private void markImportTaskFailed(KnowledgeImportTask task, ExternalKnowledgeTaskStatus externalStatus, String failureReason)
    {
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<KnowledgeImportTask> updateWrapper =
                new LambdaUpdateWrapper<KnowledgeImportTask>()
                        .eq(KnowledgeImportTask::getId, task.getId())
                        .eq(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_PROCESSING)
                        .isNull(KnowledgeImportTask::getKnowledgeUnitId)
                        .set(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_FAILED)
                        .set(KnowledgeImportTask::getTaskInfo, JSON.toJSONString(externalStatus))
                        .set(KnowledgeImportTask::getFailureReason, failureReason)
                        .set(KnowledgeImportTask::getFinishTime, now)
                        .set(KnowledgeImportTask::getDurationMs, Duration.between(task.getCreateTime(), now).toMillis())
                        .set(KnowledgeImportTask::getUpdateTime, now);
        this.update(updateWrapper);
    }

    /** {@inheritDoc} */
    @Override
    public boolean removeExpiredPendingTasks()
    {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expireTime = now.minusMinutes(kmpConfig.getKnowledgeImportPendingExpireMinutes());
        LambdaQueryWrapper<KnowledgeImportTask> updateWrapper = new LambdaQueryWrapper<KnowledgeImportTask>()
                .eq(KnowledgeImportTask::getTaskStatus, KnowledgeImportConstants.TASK_STATUS_PENDING)
                .isNull(KnowledgeImportTask::getExternalTaskId)
                .lt(KnowledgeImportTask::getCreateTime, expireTime);

        return this.remove(updateWrapper);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeImportTask(Long id, Long userId)
    {
        log.info("开始移除知识导入任务，userId={}，taskId={}", userId, id);
        KnowledgeImportTask task = getById(id);

        boolean pendingAndUnbound = KnowledgeImportConstants.TASK_STATUS_PENDING.equals(task.getTaskStatus())
                && task.getExternalTaskId() == null;
        boolean failed = KnowledgeImportConstants.TASK_STATUS_FAILED.equals(task.getTaskStatus());
        if (!pendingAndUnbound && !failed)
        {
            throw new ServiceException("当前状态不允许移除");
        }

        LambdaQueryWrapper<KnowledgeImportTask> updateWrapper = new LambdaQueryWrapper<KnowledgeImportTask>()
                .eq(KnowledgeImportTask::getId, id)
                .eq(KnowledgeImportTask::getTaskStatus, task.getTaskStatus());

        return this.remove(updateWrapper);
    }
}


