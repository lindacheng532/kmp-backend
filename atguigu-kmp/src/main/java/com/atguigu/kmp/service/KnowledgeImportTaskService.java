package com.atguigu.kmp.service;

import com.atguigu.kmp.entity.KnowledgeImportTask;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;

/**
 * <p>
 * 知识导入任务表 服务类
 * </p>
 *
 * @author atguigu
 * @since 2026-10-14
 */
public interface KnowledgeImportTaskService extends IService<KnowledgeImportTask> {

    /**
     * 分页查询未删除的导入任务并补充创建人名称。
     *
     * @param page MyBatis-Plus 分页参数
     * @return 导入任务分页数据
     */
    IPage<KnowledgeImportTask> pageImportTasks(Page<KnowledgeImportTask> page);

    /**
     * 在文件对外上传前初始化平台任务。
     *
     * @param task 文件名和知识组信息
     * @param userId 当前用户 ID
     * @return 平台任务 ID
     */
    Long initImportTask(KnowledgeImportTask task, Long userId);


    /**
     * 将外部服务返回的任务编号绑定到原平台任务。
     *
     * @param id 平台任务 ID
     * @param externalTaskId 外部任务编号
     * @param userId 当前用户 ID
     * @return 绑定后的任务
     */
    KnowledgeImportTask bindExternalTask(Long id, String externalTaskId, Long userId);

    /**
     * 扫描处理中任务并同步外部状态。
     */
    void pollProcessingTasks();

    /**
     * 清理超过配置期限且尚未绑定外部任务的待上传记录。
     *
     * @return 是否清理到过期任务
     */
    boolean removeExpiredPendingTasks();

    /**
     * 逻辑移除未绑定的待上传任务或导入失败任务。
     *
     * @param id 平台任务 ID
     * @param userId 当前用户 ID
     * @return 是否移除成功
     */
    boolean removeImportTask(Long id, Long userId);

}
