package com.atguigu.kmp.task;

import com.atguigu.kmp.config.KmpConfig;
import com.atguigu.kmp.constant.KnowledgeDashboardConstants;
import com.atguigu.kmp.constant.KnowledgeQueryConstants;
import com.atguigu.kmp.entity.KnowledgeFaqLog;
import com.atguigu.kmp.entity.KnowledgeQueryLog;
import com.atguigu.kmp.service.KnowledgeFaqLogService;
import com.atguigu.kmp.service.KnowledgeQueryLogService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 知识看板日志 Stream 单线程消费者。
 *
 * <p>事务提交后才确认消息；请求级锁、完成标记和 MySQL 查询共同保证应用级幂等。</p>
 */
@Slf4j
@Component
@SuppressWarnings("unchecked")
public class KnowledgeDashboardLogStreamConsumer
{
    @Autowired
    private RedisTemplate<Object, Object> redisTemplate;

    @Autowired
    private KnowledgeQueryLogService knowledgeQueryLogService;

    @Autowired
    private KnowledgeFaqLogService knowledgeFaqLogService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KmpConfig kmpConfig;

    private ExecutorService executorService;
    private volatile boolean running;
    private String consumerName;

    /** 创建专用单线程并启动消费循环。 */
    @PostConstruct
    public void start()
    {
        consumerName = kmpConfig.getApplicationName() + "-" + UUID.randomUUID().toString().substring(0, 8);
        running = true;
        executorService = Executors.newSingleThreadExecutor(task ->
        {
            Thread thread = new Thread(task, "kmp-dashboard-log-writer");
            thread.setDaemon(true);
            return thread;
        });
        executorService.submit(this::consumeLoop);
    }

    /** 停止消费线程并给当前事务短暂的完成时间。 */
    @PreDestroy
    public void stop()
    {
        running = false;
        if (executorService != null)
        {
            executorService.shutdownNow();
            try
            {
                executorService.awaitTermination(5, TimeUnit.SECONDS);
            }
            catch (InterruptedException exception)
            {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 持续先回收超时 Pending，再读取两类新消息。 */
    private void consumeLoop()
    {
        while (running)
        {
            try
            {
                ensureConsumerGroup(kmpConfig.getDashboardQueryLogStreamKey());
                ensureConsumerGroup(kmpConfig.getDashboardFaqLogStreamKey());
                reclaimPending(kmpConfig.getDashboardQueryLogStreamKey(),
                        KnowledgeDashboardConstants.LOG_TYPE_QUERY);
                reclaimPending(kmpConfig.getDashboardFaqLogStreamKey(),
                        KnowledgeDashboardConstants.LOG_TYPE_FAQ);
                readNewMessages();
            }
            catch (RuntimeException exception)
            {
                log.warn("知识看板日志消费循环暂时失败，consumer={}，errorType={}",
                        consumerName, exception.getClass().getSimpleName());
                pauseBeforeRetry();
            }
        }
    }

    /** Stream 不存在时先写入并删除引导记录，再幂等创建消费组。 */
    private void ensureConsumerGroup(String streamKey)
    {
        try
        {
            redisTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"),
                    kmpConfig.getDashboardConsumerGroup());
        }
        catch (DataAccessException firstException)
        {
            // 已存在的组是正常状态，不应在每轮循环写入引导消息。
            if (isBusyGroup(firstException))
            {
                return;
            }
            try
            {
                Map<Object, Object> bootstrap = Map.of("bootstrap", "true");
                RecordId recordId = redisTemplate.opsForStream().add(
                        StreamRecords.mapBacked(bootstrap).withStreamKey(streamKey));
                if (recordId != null)
                {
                    redisTemplate.opsForStream().delete(streamKey, recordId);
                }
                redisTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"),
                        kmpConfig.getDashboardConsumerGroup());
            }
            catch (DataAccessException createException)
            {
                // 并发实例可能已经完成创建；其他 Redis 故障必须交给外层重试。
                if (!isBusyGroup(createException))
                {
                    throw createException;
                }
            }
        }
    }

    /** 回收空闲超时的 Pending 消息，避免实例异常退出后永久滞留。 */
    private void reclaimPending(String streamKey, String logType)
    {
        PendingMessages pendingMessageList = redisTemplate.opsForStream().pending(streamKey,
                kmpConfig.getDashboardConsumerGroup(), Range.unbounded(),
                kmpConfig.getDashboardStreamBatchSize());
        List<RecordId> reclaimIdList = new ArrayList<>();
        for (PendingMessage pendingMessage : pendingMessageList)
        {
            if (pendingMessage.getElapsedTimeSinceLastDelivery()
                    .compareTo(kmpConfig.getDashboardStreamPendingIdle()) >= 0)
            {
                reclaimIdList.add(pendingMessage.getId());
            }
        }
        if (!reclaimIdList.isEmpty())
        {
            List<MapRecord<Object, Object, Object>> recordList = redisTemplate.opsForStream().claim(
                    streamKey, kmpConfig.getDashboardConsumerGroup(), consumerName,
                    kmpConfig.getDashboardStreamPendingIdle(),
                    reclaimIdList.toArray(RecordId[]::new));
            processRecords(streamKey, logType, recordList);
        }
    }

    /** 从同一消费组依次读取两类新消息，总批量由配置限制。 */
    private void readNewMessages()
    {
        Consumer consumer = Consumer.from(kmpConfig.getDashboardConsumerGroup(), consumerName);
        StreamReadOptions options = StreamReadOptions.empty()
                .count(kmpConfig.getDashboardStreamBatchSize())
                .block(kmpConfig.getDashboardStreamBlockTimeout());
        List<MapRecord<Object, Object, Object>> queryRecordList = redisTemplate.opsForStream().read(
                consumer, options, StreamOffset.create(kmpConfig.getDashboardQueryLogStreamKey(),
                        ReadOffset.lastConsumed()));
        processRecords(kmpConfig.getDashboardQueryLogStreamKey(),
                KnowledgeDashboardConstants.LOG_TYPE_QUERY, queryRecordList);
        List<MapRecord<Object, Object, Object>> faqRecordList = redisTemplate.opsForStream().read(
                consumer, StreamReadOptions.empty().count(kmpConfig.getDashboardStreamBatchSize()),
                StreamOffset.create(kmpConfig.getDashboardFaqLogStreamKey(), ReadOffset.lastConsumed()));
        processRecords(kmpConfig.getDashboardFaqLogStreamKey(),
                KnowledgeDashboardConstants.LOG_TYPE_FAQ, faqRecordList);
    }

    /** 按请求 ID 持锁批量落库；事务完成后写完成标记并 ACK。 */
    private void processRecords(String streamKey, String logType,
            List<MapRecord<Object, Object, Object>> recordList)
    {
        if (recordList == null || recordList.isEmpty())
        {
            return;
        }
        long beginMillis = System.currentTimeMillis();
        int ackCount = 0;
        List<MapRecord<Object, Object, Object>> lockedRecordList = new ArrayList<>();
        Map<String, List<MapRecord<Object, Object, Object>>> requestRecordMap = new HashMap<>();
        List<String> lockedKeyList = new ArrayList<>();
        for (MapRecord<Object, Object, Object> record : recordList)
        {
            String requestId = stringValue(record.getValue().get("requestId"));
            String doneKey = KnowledgeDashboardConstants.DONE_KEY_PREFIX + logType + ":" + requestId;
            // 已完成消息只需补 ACK；这覆盖事务提交后进程退出的窗口。
            if (Boolean.TRUE.equals(redisTemplate.hasKey(doneKey)))
            {
                acknowledge(streamKey, record);
                ackCount++;
                continue;
            }
            requestRecordMap.computeIfAbsent(requestId, key -> new ArrayList<>()).add(record);
        }
        for (Map.Entry<String, List<MapRecord<Object, Object, Object>>> entry : requestRecordMap.entrySet())
        {
            String lockKey = KnowledgeDashboardConstants.LOCK_KEY_PREFIX + logType + ":" + entry.getKey();
            Boolean locked = redisTemplate.opsForValue().setIfAbsent(lockKey, consumerName,
                    kmpConfig.getDashboardIdempotentLockTimeout());
            if (!Boolean.TRUE.equals(locked))
            {
                continue;
            }
            // 同批相同 requestId 共用一把锁，并全部交给 Service 按规则保留最后一条。
            lockedRecordList.addAll(entry.getValue());
            lockedKeyList.add(lockKey);
        }
        if (lockedRecordList.isEmpty())
        {
            return;
        }
        try
        {
            // 同一日志类型的消息一次调用批量事务，减少数据库往返与事务提交次数。
            if (KnowledgeDashboardConstants.LOG_TYPE_QUERY.equals(logType))
            {
                List<KnowledgeQueryLog> queryLogList = new ArrayList<>();
                for (MapRecord<Object, Object, Object> record : lockedRecordList)
                {
                    queryLogList.add(toQueryLog(record));
                }
                knowledgeQueryLogService.saveOrUpdateBatchByRequestId(queryLogList);
            }
            else
            {
                List<KnowledgeFaqLog> faqLogList = new ArrayList<>();
                for (MapRecord<Object, Object, Object> record : lockedRecordList)
                {
                    faqLogList.add(toFaqLog(record));
                }
                knowledgeFaqLogService.saveKnowledgeFaqLogBatch(faqLogList);
            }
            // 只有批量事务成功后才逐条写完成标记并 ACK。
            for (MapRecord<Object, Object, Object> record : lockedRecordList)
            {
                String requestId = stringValue(record.getValue().get("requestId"));
                String doneKey = KnowledgeDashboardConstants.DONE_KEY_PREFIX + logType + ":" + requestId;
                redisTemplate.opsForValue().set(doneKey, "1");
                acknowledge(streamKey, record);
                ackCount++;
            }
        }
        catch (RuntimeException exception)
        {
            // 批量事务失败时所有消息保持 Pending，并分别累积投递次数。
            for (MapRecord<Object, Object, Object> record : lockedRecordList)
            {
                String requestId = stringValue(record.getValue().get("requestId"));
                handleFailure(streamKey, logType, record, requestId, exception);
            }
        }
        finally
        {
            for (String lockKey : lockedKeyList)
            {
                redisTemplate.delete(lockKey);
            }
        }
        log.debug("知识看板日志批次处理完成，consumer={}，logType={}，readCount={}，ackCount={}，costMs={}",
                consumerName, logType, recordList.size(), ackCount,
                System.currentTimeMillis() - beginMillis);
    }

    /** 达到最大投递次数时写入死信并确认原消息。 */
    private void handleFailure(String streamKey, String logType,
            MapRecord<Object, Object, Object> record, String requestId, RuntimeException exception)
    {
        long deliveryCount = findDeliveryCount(streamKey, record.getId());
        log.error("知识看板日志落库失败，recordId={}，requestId={}，retryCount={}，errorType={}，errorMessage={}",
                record.getId().getValue(), requestId, deliveryCount,
                exception.getClass().getSimpleName(), findRootCauseMessage(exception));
        if (deliveryCount >= kmpConfig.getDashboardStreamMaxRetries())
        {
            Map<Object, Object> deadMessage = new HashMap<>(record.getValue());
            deadMessage.put("originalRecordId", record.getId().getValue());
            deadMessage.put("failureType", exception.getClass().getSimpleName());
            String deadStreamKey = KnowledgeDashboardConstants.LOG_TYPE_QUERY.equals(logType)
                    ? KnowledgeDashboardConstants.QUERY_DEAD_STREAM_KEY
                    : KnowledgeDashboardConstants.FAQ_DEAD_STREAM_KEY;
            redisTemplate.opsForStream().add(StreamRecords.mapBacked(deadMessage)
                    .withStreamKey(deadStreamKey));
            acknowledge(streamKey, record);
        }
    }

    /** 查询当前消息在消费组中的累计投递次数。 */
    private long findDeliveryCount(String streamKey, RecordId recordId)
    {
        PendingMessages pendingMessageList = redisTemplate.opsForStream().pending(streamKey,
                kmpConfig.getDashboardConsumerGroup(),
                Range.closed(recordId.getValue(), recordId.getValue()), 1);
        return pendingMessageList.isEmpty() ? 1L : pendingMessageList.get(0).getTotalDeliveryCount();
    }

    /** 提取最底层异常信息，使异步落库失败能够直接定位到 SQL 或字段原因。 */
    private String findRootCauseMessage(RuntimeException exception)
    {
        Throwable rootCause = exception;
        while (rootCause.getCause() != null)
        {
            rootCause = rootCause.getCause();
        }
        return rootCause.getMessage();
    }

    /** 将 Stream 字段转换为直接查询日志实体。 */
    private KnowledgeQueryLog toQueryLog(MapRecord<Object, Object, Object> record)
    {
        Map<Object, Object> valueMap = record.getValue();
        KnowledgeQueryLog queryLog = new KnowledgeQueryLog();
        queryLog.setRequestId(stringValue(valueMap.get("requestId")));
        queryLog.setRewirttenQuery(stringValue(valueMap.get("rewirttenQuery")));
        queryLog.setUserId(nullableLong(valueMap.get("userId")));
        queryLog.setRequestStartTime(LocalDateTime.parse(stringValue(valueMap.get("requestStartTime"))));
        queryLog.setFirstTokenTime(nullableDateTime(valueMap.get("firstTokenTime")));
        queryLog.setInputTokenCount(nullableLong(valueMap.get("inputTokenCount")));
        queryLog.setOutputTokenCount(nullableLong(valueMap.get("outputTokenCount")));
        queryLog.setItemNames(readItemNames(valueMap.get("itemNames")));
        queryLog.setQueryStatus(Integer.valueOf(stringValue(valueMap.get("queryStatus"))));
        // 兼容发布前已经进入 Stream 的旧消息，缺少字段时按正常回答处理。
        queryLog.setAnswerType(integerValue(valueMap.get("answerType"),
                KnowledgeQueryConstants.ANSWER_TYPE_NORMAL));
        queryLog.setFeedbackStatus(KnowledgeQueryConstants.FEEDBACK_NONE);
        queryLog.setCreateTime(LocalDateTime.now());
        queryLog.setIsDeleted(0);
        return queryLog;
    }

    /** 将 Stream 字段转换为 FAQ 日志实体。 */
    private KnowledgeFaqLog toFaqLog(MapRecord<Object, Object, Object> record)
    {
        Map<Object, Object> valueMap = record.getValue();
        KnowledgeFaqLog faqLog = new KnowledgeFaqLog();
        faqLog.setRequestId(stringValue(valueMap.get("requestId")));
        faqLog.setUserId(Long.valueOf(stringValue(valueMap.get("userId"))));
        faqLog.setQuestionClusterId(Long.valueOf(stringValue(valueMap.get("questionClusterId"))));
        faqLog.setKnowledgeUnitId(Long.valueOf(stringValue(valueMap.get("knowledgeUnitId"))));
        faqLog.setVisitTime(LocalDateTime.parse(stringValue(valueMap.get("visitTime"))));
        faqLog.setCreateUserId(faqLog.getUserId());
        faqLog.setCreateTime(LocalDateTime.now());
        faqLog.setIsDeleted(0);
        return faqLog;
    }

    /** 反序列化外部知识库匹配到的知识单元名称。 */
    private List<String> readItemNames(Object value)
    {
        try
        {
            return objectMapper.readValue(stringValue(value), new TypeReference<List<String>>() { });
        }
        catch (Exception exception)
        {
            throw new IllegalArgumentException("匹配知识单元名称无法解析", exception);
        }
    }

    /** 确认已成功处理的消息。 */
    private void acknowledge(String streamKey, MapRecord<Object, Object, Object> record)
    {
        redisTemplate.opsForStream().acknowledge(streamKey,
                kmpConfig.getDashboardConsumerGroup(), record.getId());
    }

    /** 判断异常是否仅表示消费组已经存在。 */
    private boolean isBusyGroup(DataAccessException exception)
    {
        Throwable currentException = exception;
        // Redis 驱动可能把服务端错误包装到多层 cause 中，需要逐层识别。
        while (currentException != null)
        {
            String message = currentException.getMessage();
            if (message != null && message.contains("BUSYGROUP"))
            {
                return true;
            }
            currentException = currentException.getCause();
        }
        return false;
    }

    /** Redis 故障时短暂停顿，防止单线程空转占满 CPU。 */
    private void pauseBeforeRetry()
    {
        try
        {
            Thread.sleep(2000L);
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
        }
    }

    /** 读取 Stream 字符串字段。 */
    private String stringValue(Object value)
    {
        return value == null ? "" : value.toString();
    }

    /** 读取可空 Long 字段。 */
    private Long nullableLong(Object value)
    {
        String text = stringValue(value);
        return text.isBlank() ? null : Long.valueOf(text);
    }

    /** 读取整数并为历史 Stream 消息提供兼容默认值。 */
    private Integer integerValue(Object value, int defaultValue)
    {
        String text = stringValue(value);
        return text.isBlank() ? defaultValue : Integer.valueOf(text);
    }

    /** 读取可空时间字段。 */
    private LocalDateTime nullableDateTime(Object value)
    {
        String text = stringValue(value);
        return text.isBlank() ? null : LocalDateTime.parse(text);
    }
}
