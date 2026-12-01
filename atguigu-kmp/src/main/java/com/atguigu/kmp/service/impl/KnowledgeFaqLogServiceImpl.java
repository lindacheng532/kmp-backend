package com.atguigu.kmp.service.impl;

import com.atguigu.kmp.config.KmpConfig;
import com.atguigu.kmp.constant.KnowledgeDashboardConstants;
import com.atguigu.kmp.entity.KnowledgeFaqLog;
import com.atguigu.kmp.mapper.KnowledgeFaqLogMapper;
import com.atguigu.kmp.service.KnowledgeFaqLogService;
import com.atguigu.kmp.service.KnowledgeQuestionClusterService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FAQ 成功访问日志服务实现。
 */
@Slf4j
@Service
public class KnowledgeFaqLogServiceImpl
        extends ServiceImpl<KnowledgeFaqLogMapper, KnowledgeFaqLog>
        implements KnowledgeFaqLogService
{
    @Autowired
    private RedisTemplate<Object, Object> redisTemplate;

    @Autowired
    @Lazy
    private KnowledgeQuestionClusterService knowledgeQuestionClusterService;

    @Autowired
    private KmpConfig kmpConfig;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** {@inheritDoc} */
    @Override
    public void enqueueKnowledgeFaqLog(String requestId, Long userId,
            Long questionClusterId, Long knowledgeUnitId, LocalDateTime visitTime)
    {
        String normalizedRequestId = requestId == null ? "" : requestId.trim();
        if (normalizedRequestId.isEmpty()
                || normalizedRequestId.length() > KnowledgeDashboardConstants.MAX_REQUEST_ID_LENGTH)
        {
            throw new ServiceException("请求 ID 长度必须为1至128个字符");
        }
        KnowledgeFaqLog faqLog = buildFaqLog(normalizedRequestId, userId,
                questionClusterId, knowledgeUnitId, visitTime);
        Map<Object, Object> message = new LinkedHashMap<>();
        message.put("requestId", normalizedRequestId);
        message.put("userId", userId.toString());
        message.put("questionClusterId", questionClusterId.toString());
        message.put("knowledgeUnitId", knowledgeUnitId.toString());
        message.put("visitTime", faqLog.getVisitTime().toString());
        log.debug("开始写入 FAQ 访问日志，requestId={}，userId={}，questionClusterId={}",
                normalizedRequestId, userId, questionClusterId);
        try
        {
            MapRecord<Object, Object, Object> record = StreamRecords.mapBacked(message)
                    .withStreamKey(kmpConfig.getDashboardFaqLogStreamKey());
            redisTemplate.opsForStream().add(record);
            redisTemplate.opsForStream().trim(kmpConfig.getDashboardFaqLogStreamKey(),
                    kmpConfig.getDashboardStreamMaxLength(), true);
            log.debug("完成写入 FAQ 访问日志，requestId={}，questionClusterId={}",
                    normalizedRequestId, questionClusterId);
        }
        catch (RuntimeException redisException)
        {
            // FAQ 答案已生成，Redis 故障时同步落库，不能因此撤回有权答案。
            log.warn("FAQ 日志写入 Redis 失败，执行同步降级，requestId={}，errorType={}",
                    normalizedRequestId, redisException.getClass().getSimpleName());
            try
            {
                // 显式新事务确保同类内部调用也能在计数失败时回滚新增日志。
                new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                        saveKnowledgeFaqLogBatch(List.of(faqLog)));
            }
            catch (RuntimeException databaseException)
            {
                log.error("FAQ 日志同步降级失败，requestId={}，questionClusterId={}，errorType={}",
                        normalizedRequestId, questionClusterId,
                        databaseException.getClass().getSimpleName());
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveKnowledgeFaqLogBatch(List<KnowledgeFaqLog> knowledgeFaqLogList)
    {
        if (knowledgeFaqLogList == null || knowledgeFaqLogList.isEmpty())
        {
            return;
        }
        // 同批请求 ID 只保留第一条，保证一次页面点击最多累加一次。
        Map<String, KnowledgeFaqLog> uniqueLogMap = new LinkedHashMap<>();
        for (KnowledgeFaqLog faqLog : knowledgeFaqLogList)
        {
            uniqueLogMap.putIfAbsent(faqLog.getRequestId(), faqLog);
        }
        List<KnowledgeFaqLog> existingLogList = list(
                new LambdaQueryWrapper<KnowledgeFaqLog>()
                        .in(KnowledgeFaqLog::getRequestId, uniqueLogMap.keySet()));
        for (KnowledgeFaqLog existingLog : existingLogList)
        {
            uniqueLogMap.remove(existingLog.getRequestId());
        }
        List<KnowledgeFaqLog> insertList = new ArrayList<>(uniqueLogMap.values());
        if (!insertList.isEmpty())
        {
            saveBatch(insertList);
        }
        // 日志新增与点选次数必须处于同一事务，重复事件不再执行累加。
        for (KnowledgeFaqLog faqLog : insertList)
        {
            boolean updated = knowledgeQuestionClusterService.increaseFaqClickCount(
                    faqLog.getQuestionClusterId(), faqLog.getUserId(), LocalDateTime.now());
            if (!updated)
            {
                throw new ServiceException("FAQ 点选次数更新失败");
            }
        }
        log.debug("FAQ 日志批量落库完成，receivedCount={}，insertCount={}，duplicateCount={}",
                knowledgeFaqLogList.size(), insertList.size(),
                knowledgeFaqLogList.size() - insertList.size());
    }

    /** 创建只包含可信业务字段和审计字段的 FAQ 日志。 */
    private KnowledgeFaqLog buildFaqLog(String requestId, Long userId,
            Long questionClusterId, Long knowledgeUnitId, LocalDateTime visitTime)
    {
        if (userId == null || questionClusterId == null || knowledgeUnitId == null)
        {
            throw new ServiceException("FAQ 访问日志关键标识不能为空");
        }
        KnowledgeFaqLog faqLog = new KnowledgeFaqLog();
        faqLog.setRequestId(requestId);
        faqLog.setUserId(userId);
        faqLog.setQuestionClusterId(questionClusterId);
        faqLog.setKnowledgeUnitId(knowledgeUnitId);
        faqLog.setVisitTime(visitTime == null ? LocalDateTime.now() : visitTime);
        faqLog.setCreateUserId(userId);
        faqLog.setCreateTime(LocalDateTime.now());
        faqLog.setIsDeleted(0);
        return faqLog;
    }
}
