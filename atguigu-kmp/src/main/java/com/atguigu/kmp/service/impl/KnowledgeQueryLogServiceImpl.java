package com.atguigu.kmp.service.impl;

import com.atguigu.kmp.config.KmpConfig;
import com.atguigu.kmp.constant.KnowledgeDashboardConstants;
import com.atguigu.kmp.constant.KnowledgeQueryConstants;
import com.atguigu.kmp.constant.KnowledgeQuestionClusterCheckConstants;
import com.atguigu.kmp.dto.KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectRequest;
import com.atguigu.kmp.dto.KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult;
import com.atguigu.kmp.dto.KnowledgeQueryFeedbackModels.KnowledgeQueryFeedbackResult;
import com.atguigu.kmp.entity.KnowledgeQueryLog;
import com.atguigu.kmp.mapper.KnowledgeQueryLogMapper;
import com.atguigu.kmp.service.KnowledgeQueryLogService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * 直接知识查询日志服务实现。
 */
@Slf4j
@Service
public class KnowledgeQueryLogServiceImpl
        extends ServiceImpl<KnowledgeQueryLogMapper, KnowledgeQueryLog>
        implements KnowledgeQueryLogService
{
    private static final ZoneId BUSINESS_ZONE = ZoneId.of(KnowledgeDashboardConstants.BUSINESS_ZONE_ID);

    @Autowired
    private RedisTemplate<Object, Object> redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KmpConfig kmpConfig;

    /** {@inheritDoc} */
    @Override
    public KnowledgeQueryLogCollectResult enqueueQueryLog(KnowledgeQueryLogCollectRequest request)
    {
        validateRequest(request);
        String requestId = request.getRequestId().trim();
        List<String> itemNameList = normalizeItemNames(request.getItemNames());
        log.debug("开始接收直接查询日志，requestId={}，userId={}，status={}，answerType={}，itemCount={}",
                requestId, request.getUserId(), request.getQueryStatus(), request.getAnswerType(),
                itemNameList.size());

        Map<Object, Object> message = new LinkedHashMap<>();
        message.put("requestId", requestId);
        message.put("rewirttenQuery", nullableString(request.getRewirttenQuery()));
        message.put("userId", nullableString(request.getUserId()));
        message.put("requestStartTime", request.getRequestStartTime().atZoneSameInstant(BUSINESS_ZONE)
                .toLocalDateTime().toString());
        message.put("firstTokenTime", request.getFirstTokenTime() == null ? ""
                : request.getFirstTokenTime().atZoneSameInstant(BUSINESS_ZONE).toLocalDateTime().toString());
        message.put("inputTokenCount", nullableString(request.getInputTokenCount()));
        message.put("outputTokenCount", nullableString(request.getOutputTokenCount()));
        message.put("itemNames", writeItemNames(itemNameList));
        message.put("queryStatus", request.getQueryStatus().toString());
        message.put("answerType", request.getAnswerType().toString());

        try
        {
            MapRecord<Object, Object, Object> record = StreamRecords.mapBacked(message)
                    .withStreamKey(kmpConfig.getDashboardQueryLogStreamKey());
            RecordId recordId = redisTemplate.opsForStream().add(record);
            redisTemplate.opsForStream().trim(kmpConfig.getDashboardQueryLogStreamKey(),
                    kmpConfig.getDashboardStreamMaxLength(), true);
            if (recordId == null)
            {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "查询日志暂时无法接收");
            }
            KnowledgeQueryLogCollectResult result = new KnowledgeQueryLogCollectResult();
            result.setRequestId(requestId);
            result.setAccepted(true);
            result.setStreamRecordId(recordId.getValue());
            log.debug("完成接收直接查询日志，requestId={}，recordId={}", requestId, recordId.getValue());
            return result;
        }
        catch (RuntimeException exception)
        {
            log.warn("直接查询日志写入 Redis 失败，requestId={}，errorType={}",
                    requestId, exception.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "查询日志服务暂时不可用", exception);
        }
    }

    /** {@inheritDoc} */
    @Override
    public KnowledgeQueryLog getByRequestId(String requestId)
    {
        String normalizedRequestId = requestId == null ? "" : requestId.trim();
        // 空请求 ID 不进入数据库，避免无意义的全表条件查询。
        if (normalizedRequestId.isEmpty())
        {
            return null;
        }
        return lambdaQuery()
                .eq(KnowledgeQueryLog::getRequestId, normalizedRequestId)
                .last("LIMIT 1")
                .one();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeQueryFeedbackResult updateFeedback(String requestId, Long userId,
            Integer feedbackStatus)
    {
        String normalizedRequestId = requestId == null ? "" : requestId.trim();
        validateFeedbackStatus(feedbackStatus);
        log.debug("开始提交直接查询反馈，requestId={}，userId={}，feedbackStatus={}",
                normalizedRequestId, userId, feedbackStatus);
        KnowledgeQueryLog queryLog = getByRequestId(normalizedRequestId);
        // 不区分日志不存在与不属于当前用户，避免泄露他人的查询记录。
        if (queryLog == null || userId == null || !userId.equals(queryLog.getUserId()))
        {
            log.warn("直接查询反馈日志不存在，requestId={}，userId={}", normalizedRequestId, userId);
            throw new ServiceException("查询日志尚未生成，请稍后重试");
        }
        // 资料缺失、权限拒答和澄清追问均不是可评价的正常回答。
        if (!Integer.valueOf(KnowledgeQueryConstants.ANSWER_TYPE_NORMAL).equals(queryLog.getAnswerType()))
        {
            log.warn("直接查询回答不支持反馈，requestId={}，userId={}", normalizedRequestId, userId);
            throw new ServiceException("该回答不支持反馈");
        }
        Integer oldFeedbackStatus = queryLog.getFeedbackStatus();
        // 相同反馈重复提交是幂等成功，不产生无意义的更新时间变更。
        if (!feedbackStatus.equals(oldFeedbackStatus))
        {
            lambdaUpdate()
                    .eq(KnowledgeQueryLog::getId, queryLog.getId())
                    .set(KnowledgeQueryLog::getFeedbackStatus, feedbackStatus)
                    .set(KnowledgeQueryLog::getUpdateTime, LocalDateTime.now())
                    .update();
        }
        KnowledgeQueryFeedbackResult result = new KnowledgeQueryFeedbackResult();
        result.setRequestId(normalizedRequestId);
        result.setFeedbackStatus(feedbackStatus);
        log.info("直接查询反馈已保存，requestId={}，userId={}，feedbackStatus={}",
                normalizedRequestId, userId, feedbackStatus);
        log.debug("完成提交直接查询反馈，requestId={}，userId={}，oldFeedbackStatus={}，newFeedbackStatus={}",
                normalizedRequestId, userId, oldFeedbackStatus, feedbackStatus);
        return result;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveOrUpdateBatchByRequestId(List<KnowledgeQueryLog> queryLogList)
    {
        if (queryLogList == null || queryLogList.isEmpty())
        {
            return;
        }
        // 同批重复消息保留最后一条，使稍后到达的终态补正覆盖早先快照。
        Map<String, KnowledgeQueryLog> latestLogMap = new LinkedHashMap<>();
        for (KnowledgeQueryLog queryLog : queryLogList)
        {
            latestLogMap.put(queryLog.getRequestId(), queryLog);
        }
        Collection<String> requestIds = latestLogMap.keySet();
        Map<String, KnowledgeQueryLog> existingLogMap = new LinkedHashMap<>();
        for (KnowledgeQueryLog existingLog : list(
                new LambdaQueryWrapper<KnowledgeQueryLog>()
                        .in(KnowledgeQueryLog::getRequestId, requestIds)))
        {
            existingLogMap.put(existingLog.getRequestId(), existingLog);
        }

        List<KnowledgeQueryLog> insertList = new ArrayList<>();
        List<KnowledgeQueryLog> updateList = new ArrayList<>();
        for (KnowledgeQueryLog queryLog : latestLogMap.values())
        {
            KnowledgeQueryLog existingLog = existingLogMap.get(queryLog.getRequestId());
            // 历史记录存在时只补正终态业务字段，保留原创建审计信息。
            if (existingLog == null)
            {
                insertList.add(queryLog);
            }
            else
            {
                queryLog.setId(existingLog.getId());
                queryLog.setCreateTime(existingLog.getCreateTime());
                // 异步终态补正不能覆盖用户可能已经提交的反馈。
                queryLog.setFeedbackStatus(existingLog.getFeedbackStatus());
                queryLog.setUpdateTime(LocalDateTime.now());
                updateList.add(queryLog);
            }
        }
        if (!insertList.isEmpty())
        {
            saveBatch(insertList);
        }
        if (!updateList.isEmpty())
        {
            updateBatchById(updateList);
        }
        log.debug("直接查询日志批量落库完成，receivedCount={}，insertCount={}，updateCount={}",
                queryLogList.size(), insertList.size(), updateList.size());
    }

    /** {@inheritDoc} */
    @Override
    public List<KnowledgeQueryLog> findPendingQuestions(LocalDateTime rangeEndTime)
    {
        log.debug("开始读取待检测问题，rangeEnd={}", rangeEndTime);
        List<KnowledgeQueryLog> questions = lambdaQuery()
                .lt(KnowledgeQueryLog::getRequestStartTime, rangeEndTime)
                .eq(KnowledgeQueryLog::getClusterCheckStatus,
                        KnowledgeQuestionClusterCheckConstants.CHECK_PENDING)
                .apply("CHAR_LENGTH(TRIM(rewirtten_query)) > 0")
                .apply("JSON_LENGTH(item_names) > 0")
                .orderByAsc(KnowledgeQueryLog::getRequestStartTime, KnowledgeQueryLog::getId)
                .list();
        log.debug("待检测问题读取完成，count={}", questions.size());
        return questions;
    }

    /** 校验业务规则，防止绕过 Bean Validation 的内部调用写入非法终态。 */
    private void validateRequest(KnowledgeQueryLogCollectRequest request)
    {
        if (request == null || request.getRequestId() == null
                || request.getRequestId().trim().isEmpty()
                || request.getRequestId().trim().length() > KnowledgeDashboardConstants.MAX_REQUEST_ID_LENGTH)
        {
            throw badRequest("请求 ID 长度必须为1至128个字符");
        }
        if (request.getRequestStartTime() == null)
        {
            throw badRequest("请求开始时间不能为空");
        }
        if (!Integer.valueOf(KnowledgeDashboardConstants.QUERY_STATUS_SUCCESS).equals(request.getQueryStatus())
                && !Integer.valueOf(KnowledgeDashboardConstants.QUERY_STATUS_FAILED).equals(request.getQueryStatus()))
        {
            throw badRequest("查询终态只能为1或2");
        }
        if (request.getAnswerType() == null
                || request.getAnswerType() < KnowledgeQueryConstants.ANSWER_TYPE_NORMAL
                || request.getAnswerType() > KnowledgeQueryConstants.ANSWER_TYPE_CLARIFY)
        {
            throw badRequest("回答类型只能为0至3");
        }
        if (request.getInputTokenCount() != null && request.getInputTokenCount() < 0
                || request.getOutputTokenCount() != null && request.getOutputTokenCount() < 0)
        {
            throw badRequest("Token 数不能为负数");
        }
        if (request.getFirstTokenTime() != null
                && request.getFirstTokenTime().isBefore(request.getRequestStartTime()))
        {
            throw badRequest("首 Token 时间不能早于请求开始时间");
        }
    }

    /** 校验反馈只允许有帮助或无帮助。 */
    private void validateFeedbackStatus(Integer feedbackStatus)
    {
        if (!Integer.valueOf(KnowledgeQueryConstants.FEEDBACK_HELPFUL).equals(feedbackStatus)
                && !Integer.valueOf(KnowledgeQueryConstants.FEEDBACK_UNHELPFUL).equals(feedbackStatus))
        {
            throw badRequest("反馈状态不正确");
        }
    }

    /** 清理知识单元名称并按名称去重。 */
    private List<String> normalizeItemNames(List<String> itemNameList)
    {
        Map<String, String> itemNameMap = new LinkedHashMap<>();
        if (itemNameList == null)
        {
            return List.of();
        }
        // 同一次查询匹配到相同名称时只统计一次。
        for (String itemName : itemNameList)
        {
            if (itemName == null || itemName.trim().isEmpty())
            {
                continue;
            }
            String normalizedName = itemName.trim();
            if (normalizedName.length() > KnowledgeDashboardConstants.MAX_KNOWLEDGE_UNIT_NAME_LENGTH)
            {
                throw badRequest("匹配知识单元名称不能超过128个字符");
            }
            itemNameMap.put(normalizedName, normalizedName);
        }
        if (itemNameMap.size() > KnowledgeDashboardConstants.MAX_MATCHED_ITEM_NAME_COUNT)
        {
            throw badRequest("匹配知识单元名称不能超过100个");
        }
        return new ArrayList<>(itemNameMap.values());
    }

    /** 将知识单元名称序列化为 Stream 字段。 */
    private String writeItemNames(List<String> itemNameList)
    {
        try
        {
            return objectMapper.writeValueAsString(itemNameList);
        }
        catch (JsonProcessingException exception)
        {
            throw badRequest("匹配知识单元名称格式不正确");
        }
    }

    /** 将可空数字转换为 Stream 可保存的字符串。 */
    private String nullableString(Object value)
    {
        return value == null ? "" : value.toString();
    }

    /** 创建符合开放接口契约的 HTTP 400 参数异常。 */
    private ResponseStatusException badRequest(String message)
    {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
