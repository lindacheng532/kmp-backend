package com.atguigu.kmp.service.impl;

import com.atguigu.kmp.client.KnowledgeQwenRerankerClient;
import com.atguigu.kmp.constant.KnowledgeQueryConstants;
import com.atguigu.kmp.constant.KnowledgeQuestionClusterCheckConstants;
import com.atguigu.kmp.constant.QuestionClusterConstants;
import com.atguigu.kmp.dto.KnowledgeQwenRerankerModels;
import com.atguigu.kmp.dto.KnowledgeRecentQuestion;
import com.atguigu.kmp.entity.KnowledgeQueryLog;
import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.atguigu.kmp.entity.KnowledgeUnit;
import com.atguigu.kmp.service.*;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 单题问题簇三层判断、关联和建簇实现。
 */
@Slf4j
@Service
public class KnowledgeQuestionClusterMatchServiceImpl
        implements KnowledgeQuestionClusterMatchService
{
    @Autowired
    private KnowledgeQueryLogService queryLogService;

    @Autowired
    private KnowledgeQuestionClusterService questionClusterService;

    @Autowired
    private KnowledgeUnitService knowledgeUnitService;

    @Autowired
    private KnowledgeQuestionClusterVectorService vectorService;

    @Autowired
    private KnowledgeQwenRerankerClient rerankerClient;

    @Autowired
    private KnowledgeQuestionClusterSemanticService semanticService;

    @Value("${kmp.question-cluster-check.candidate-top-k:10}")
    private int candidateTopK;

    @Value("${kmp.question-cluster-check.high-score:0.85}")
    private BigDecimal highScore;

    @Value("${kmp.question-cluster-check.medium-score:0.65}")
    private BigDecimal mediumScore;

    @Value("${kmp.question-cluster-check.pending-count:5}")
    private long pendingCount;

    /** {@inheritDoc} */
    @Override
    public int matchQuestion(Long taskId, KnowledgeQueryLog question, Long operatorUserId)
    {
        String rewrittenQuestion = question.getRewirttenQuery().trim();
        log.info("-------------------- [问题簇检测][单题开始] taskId={}，questionId={} --------------------",
                taskId, question.getId());

        // 已保存问题簇 ID 表示上次仅向量写入失败，本次直接补写，禁止重复建簇。
        if (question.getQuestionClusterId() != null)
        {
            KnowledgeQuestionCluster retryCluster = questionClusterService
                    .getById(question.getQuestionClusterId());
            if (retryCluster == null)
            {
                throw new ServiceException("待补写向量的问题簇不存在");
            }
            log.info("[问题簇检测][恢复处理] 复用已创建问题簇并补写向量，questionId={}，questionClusterId={}",
                    question.getId(), retryCluster.getId());
            vectorService.saveQuestionClusterVector(retryCluster);
            completeQuestion(question, retryCluster.getId());
            logSingleResult(taskId, question.getId(), "补写向量并完成", retryCluster.getId());
            return KnowledgeQuestionClusterCheckConstants.ACTION_CREATED;
        }

        List<String> itemNames = question.getItemNames();
        // 第一层只接受唯一知识单元，多知识单元问题不适合自动归簇。
        if (itemNames.size() > 1)
        {
            question.setClusterCheckStatus(KnowledgeQuestionClusterCheckConstants.CHECK_SKIPPED);
            question.setUpdateTime(LocalDateTime.now());
            queryLogService.updateById(question);
            log.info("[问题簇检测][第一层：知识单元判断] 结果=跳过，questionId={}，有效知识单元数量={}",
                    question.getId(), itemNames.size());
            logSingleResult(taskId, question.getId(), "跳过多知识单元问题", null);
            return KnowledgeQuestionClusterCheckConstants.ACTION_SKIPPED;
        }

        String submittedItemName = itemNames.get(0).trim();
        List<KnowledgeUnit> units = knowledgeUnitService.list(
                new LambdaQueryWrapper<KnowledgeUnit>()
                        .eq(KnowledgeUnit::getKnowledgeUnitName, submittedItemName)
                        .last("LIMIT 2"));
        if (units.size() != 1)
        {
            throw new ServiceException("知识单元名称无法唯一匹配");
        }
        KnowledgeUnit unit = units.get(0);
        log.info("[问题簇检测][第一层：知识单元判断] 结果=通过，questionId={}，knowledgeUnitId={}，itemName={}",
                question.getId(), unit.getId(), unit.getKnowledgeUnitName());

        QuestionMetricDeltas metricDeltas = resolveQuestionMetricDeltas(question);
        List<KnowledgeQuestionCluster> activeClusters = questionClusterService.list(
                new LambdaQueryWrapper<KnowledgeQuestionCluster>()
                        .eq(KnowledgeQuestionCluster::getKnowledgeUnitId, unit.getId())
                        .orderByAsc(KnowledgeQuestionCluster::getId));
        // 当前知识单元没有历史问题簇时，没有必要调用任何模型。
        if (activeClusters.isEmpty())
        {
            log.info("[问题簇检测][第二层：候选判断] 当前知识单元没有问题簇，直接新建，questionId={}",
                    question.getId());
            Long clusterId = createCluster(question, unit, operatorUserId, metricDeltas);
            logSingleResult(taskId, question.getId(), "新建问题簇", clusterId);
            return KnowledgeQuestionClusterCheckConstants.ACTION_CREATED;
        }

        List<KnowledgeQuestionCluster> candidates = vectorService.searchCandidates(
                rewrittenQuestion, unit.getKnowledgeUnitName().trim(), unit.getId(), candidateTopK);
        log.info("[问题簇检测][第二层：向量召回] questionId={}，有效候选数量={}，TopK={}",
                question.getId(), candidates.size(), candidateTopK);
        // 向量库无有效候选时按新问题处理，避免引入失败明细和人工重试。
        if (candidates.isEmpty())
        {
            Long clusterId = createCluster(question, unit, operatorUserId, metricDeltas);
            log.info("[问题簇检测][第二层：候选判断] 结果=无候选，新建问题簇，questionId={}，questionClusterId={}",
                    question.getId(), clusterId);
            logSingleResult(taskId, question.getId(), "新建问题簇", clusterId);
            return KnowledgeQuestionClusterCheckConstants.ACTION_CREATED;
        }

        List<KnowledgeQwenRerankerModels.RankedCandidate> ranked = rerankerClient
                .rerank(rewrittenQuestion, candidates);
        KnowledgeQwenRerankerModels.RankedCandidate first = ranked.get(0);
        BigDecimal firstScore = first.getScore();
        log.info("[问题簇检测][第二层：重排判断] questionId={}，第一候选ID={}，得分={}，高分阈值={}，中分阈值={}",
                question.getId(), first.getCandidate().getId(), firstScore, highScore, mediumScore);

        // 高分直接关联，低分直接建簇，只有中间灰区才进入第三层 LLM 判断。
        if (firstScore.compareTo(highScore) >= 0)
        {
            Long clusterId = associateCluster(first.getCandidate(), question, operatorUserId, metricDeltas);
            log.info("[问题簇检测][第二层：重排判断] 结果=高分直接关联，questionId={}，questionClusterId={}",
                    question.getId(), clusterId);
            logSingleResult(taskId, question.getId(), "关联已有问题簇", clusterId);
            return KnowledgeQuestionClusterCheckConstants.ACTION_MATCHED;
        }
        if (firstScore.compareTo(mediumScore) < 0)
        {
            Long clusterId = createCluster(question, unit, operatorUserId, metricDeltas);
            log.info("[问题簇检测][第二层：重排判断] 结果=低分新建，questionId={}，questionClusterId={}",
                    question.getId(), clusterId);
            logSingleResult(taskId, question.getId(), "新建问题簇", clusterId);
            return KnowledgeQuestionClusterCheckConstants.ACTION_CREATED;
        }

        boolean matched = semanticService.shouldMatch(rewrittenQuestion, first.getCandidate());
        if (matched)
        {
            Long clusterId = associateCluster(first.getCandidate(), question, operatorUserId, metricDeltas);
            logSingleResult(taskId, question.getId(), "LLM 判断后关联", clusterId);
            return KnowledgeQuestionClusterCheckConstants.ACTION_MATCHED;
        }
        Long clusterId = createCluster(question, unit, operatorUserId, metricDeltas);
        logSingleResult(taskId, question.getId(), "LLM 判断后新建", clusterId);
        return KnowledgeQuestionClusterCheckConstants.ACTION_CREATED;
    }

    /** 新建问题簇，先保存 ID 再写入向量，失败后可在下个批次原位补写。 */
    private Long createCluster(KnowledgeQueryLog question, KnowledgeUnit unit,
            Long operatorUserId, QuestionMetricDeltas metricDeltas)
    {
        String rewrittenQuestion = question.getRewirttenQuery().trim();
        if (rewrittenQuestion.length() > QuestionClusterConstants.MAX_QUESTION_LENGTH)
        {
            throw new ServiceException("新建问题簇的标准问题不能超过200个字符");
        }
        KnowledgeQuestionCluster cluster = new KnowledgeQuestionCluster();
        cluster.setStandardQuestion(rewrittenQuestion);
        cluster.setStandardAnswer(null);
        cluster.setKnowledgeUnitId(unit.getId());
        cluster.setKnowledgeGroupId(unit.getKnowledgeGroupId());
        cluster.setStatus(QuestionClusterConstants.STATUS_ACCUMULATING);
        cluster.setAssociationCount(1L);
        cluster.setFaqClickCount(0L);
        cluster.setExposureCount(0L);
        cluster.setHelpfulCount((long) metricDeltas.helpfulDelta());
        cluster.setUnhelpfulCount((long) metricDeltas.unhelpfulDelta());
        cluster.setRefusalCount((long) metricDeltas.refusalDelta());
        cluster.setRecentQuestions(List.of(toRecentQuestion(question)));
        cluster.setCreateUserId(operatorUserId);
        cluster.setCreateTime(LocalDateTime.now());
        cluster.setIsDeleted(0);
        questionClusterService.save(cluster);

        // 先把新簇 ID 写回查询日志，向量失败后的自然重试不会重复建簇。
        question.setQuestionClusterId(cluster.getId());
        question.setUpdateTime(LocalDateTime.now());
        queryLogService.updateById(question);
        vectorService.saveQuestionClusterVector(cluster);
        completeQuestion(question, cluster.getId());
        return cluster.getId();
    }

    /** 串行累计已有问题簇，并把查询日志标记为已完成。 */
    private Long associateCluster(KnowledgeQuestionCluster candidate, KnowledgeQueryLog question,
            Long operatorUserId, QuestionMetricDeltas metricDeltas)
    {
        KnowledgeQuestionCluster current = questionClusterService.getById(candidate.getId());
        if (current == null)
        {
            throw new ServiceException("候选问题簇已失效");
        }
        List<KnowledgeRecentQuestion> recentQuestions = new ArrayList<>(current.getRecentQuestions() == null
                ? List.of() : current.getRecentQuestions());
        recentQuestions.removeIf(item -> question.getId().toString().equals(item.getQuestionId()));
        recentQuestions.add(0, toRecentQuestion(question));
        if (recentQuestions.size() > 10)
        {
            recentQuestions = new ArrayList<>(recentQuestions.subList(0, 10));
        }

        long newCount = valueOrZero(current.getAssociationCount()) + 1;
        current.setAssociationCount(newCount);
        current.setHelpfulCount(valueOrZero(current.getHelpfulCount()) + metricDeltas.helpfulDelta());
        current.setUnhelpfulCount(valueOrZero(current.getUnhelpfulCount()) + metricDeltas.unhelpfulDelta());
        current.setRefusalCount(valueOrZero(current.getRefusalCount()) + metricDeltas.refusalDelta());
        current.setRecentQuestions(recentQuestions);
        // 串行任务不再使用旧值 CAS，达到累计阈值时直接转为待发布。
        if (newCount >= pendingCount
                && Integer.valueOf(QuestionClusterConstants.STATUS_ACCUMULATING).equals(current.getStatus()))
        {
            current.setStatus(QuestionClusterConstants.STATUS_PENDING);
        }
        current.setUpdateUserId(operatorUserId);
        current.setUpdateTime(LocalDateTime.now());
        questionClusterService.updateById(current);
        completeQuestion(question, current.getId());
        return current.getId();
    }

    /** 将查询日志标记为已完成并保存问题簇 ID。 */
    private void completeQuestion(KnowledgeQueryLog question, Long clusterId)
    {
        question.setClusterCheckStatus(KnowledgeQuestionClusterCheckConstants.CHECK_COMPLETED);
        question.setQuestionClusterId(clusterId);
        question.setUpdateTime(LocalDateTime.now());
        queryLogService.updateById(question);
    }

    /** 将查询日志转换为最近关联问题快照。 */
    private KnowledgeRecentQuestion toRecentQuestion(KnowledgeQueryLog question)
    {
        KnowledgeRecentQuestion recentQuestion = new KnowledgeRecentQuestion();
        recentQuestion.setQuestionId(question.getId().toString());
        recentQuestion.setRewrittenQuestion(question.getRewirttenQuery().trim());
        recentQuestion.setQuestionTime(question.getRequestStartTime());
        return recentQuestion;
    }

    /** 根据反馈状态和回答类型计算三个累计增量。 */
    private QuestionMetricDeltas resolveQuestionMetricDeltas(KnowledgeQueryLog question)
    {
        int helpfulDelta = Integer.valueOf(KnowledgeQueryConstants.FEEDBACK_HELPFUL)
                .equals(question.getFeedbackStatus()) ? 1 : 0;
        int unhelpfulDelta = Integer.valueOf(KnowledgeQueryConstants.FEEDBACK_UNHELPFUL)
                .equals(question.getFeedbackStatus()) ? 1 : 0;
        int refusalDelta = Integer.valueOf(KnowledgeQueryConstants.ANSWER_TYPE_MISSING)
                .equals(question.getAnswerType()) ? 1 : 0;
        return new QuestionMetricDeltas(helpfulDelta, unhelpfulDelta, refusalDelta);
    }

    /** 将可能为空的累计值转换为零。 */
    private long valueOrZero(Long value)
    {
        return value == null ? 0L : value;
    }

    /** 显著打印单题最终动作。 */
    private void logSingleResult(Long taskId, Long questionId, String result, Long clusterId)
    {
        log.info("-------------------- [问题簇检测][单题完成] taskId={}，questionId={}，结果={}，questionClusterId={} --------------------",
                taskId, questionId, result, clusterId);
    }

    /** 单个问题对问题簇三个统计字段的增量。 */
    private record QuestionMetricDeltas(int helpfulDelta, int unhelpfulDelta, int refusalDelta)
    {
    }
}
