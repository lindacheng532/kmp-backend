package com.atguigu.kmp.service;

import com.atguigu.kmp.entity.KnowledgeFaqLog;
import com.baomidou.mybatisplus.spring.service.IService;

import java.time.LocalDateTime;
import java.util.List;

/**
 * FAQ 成功访问日志服务。
 */
public interface KnowledgeFaqLogService extends IService<KnowledgeFaqLog>
{
    /** 将成功访问事件写入 Stream；Redis 故障时同步降级。 */
    void enqueueKnowledgeFaqLog(String requestId, Long userId,
            Long questionClusterId, Long knowledgeUnitId, LocalDateTime visitTime);

    /** 幂等保存 FAQ 日志并在同一事务中增加点选次数。 */
    void saveKnowledgeFaqLogBatch(List<KnowledgeFaqLog> knowledgeFaqLogList);
}
