package com.atguigu.kmp.service;

import com.atguigu.kmp.dto.KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectRequest;
import com.atguigu.kmp.dto.KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult;
import com.atguigu.kmp.dto.KnowledgeQueryFeedbackModels.KnowledgeQueryFeedbackResult;
import com.atguigu.kmp.entity.KnowledgeQueryLog;
import com.baomidou.mybatisplus.spring.service.IService;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 直接知识查询日志服务。
 */
public interface KnowledgeQueryLogService extends IService<KnowledgeQueryLog>
{
    /** 校验跨系统日志并写入 Redis Stream。 */
    KnowledgeQueryLogCollectResult enqueueQueryLog(KnowledgeQueryLogCollectRequest request);

    /** 按请求 ID 查询未删除的直接查询日志。 */
    KnowledgeQueryLog getByRequestId(String requestId);

    /** 读取截止时间前仍待检测且具有改写问题和知识单元的日志。 */
    List<KnowledgeQueryLog> findPendingQuestions(LocalDateTime rangeEndTime);

    /** 校验日志归属和回答类型后更新用户反馈。 */
    KnowledgeQueryFeedbackResult updateFeedback(String requestId, Long userId,
            Integer feedbackStatus);

    /** 消费者按请求 ID 幂等批量新增或补正日志。 */
    void saveOrUpdateBatchByRequestId(List<KnowledgeQueryLog> queryLogList);
}
