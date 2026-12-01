package com.atguigu.kmp.service.impl;

/**
 * <p>
 * 问题簇表 服务实现类
 * </p>
 *
 * @author atguigu
 * @since 2026-10-14
 */

import com.atguigu.kmp.client.ExternalQuestionClusterClient;
import com.atguigu.kmp.client.FaqSearchClient;
import com.atguigu.kmp.constant.QuestionClusterConstants;
import com.atguigu.kmp.dto.KnowledgeFaqModels;
import com.atguigu.kmp.entity.KnowledgeGroup;
import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.atguigu.kmp.entity.KnowledgeUnit;
import com.atguigu.kmp.mapper.KnowledgeQuestionClusterMapper;
import com.atguigu.kmp.service.*;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 问题簇业务实现，负责归属校验、外部同步和发布状态一致性。
 */
@Slf4j
@Service
public class KnowledgeQuestionClusterServiceImpl
        extends ServiceImpl<KnowledgeQuestionClusterMapper, KnowledgeQuestionCluster>
        implements KnowledgeQuestionClusterService
{
    private static final int FAQ_RECOMMENDATION_LIMIT = 5;

    private static final int FAQ_SUGGESTION_LIMIT = 10;

    private static final int FAQ_SUGGESTION_MIN_LENGTH = 5;

    private static final int FAQ_KEYWORD_MAX_LENGTH = 500;

    private static final int ITEM_NAME_MAX_LENGTH = 128;

    private static final double FAQ_SUGGESTION_MIN_SCORE = 0.60D;

    @Autowired
    private KnowledgeQuestionClusterMapper knowledgeQuestionClusterMapper;

    @Autowired
    private KnowledgeUnitService knowledgeUnitService;

    @Autowired
    private KnowledgeGroupService knowledgeGroupService;

    @Autowired
    private ExternalQuestionClusterClient externalQuestionClusterClient;

    @Autowired
    private KnowledgeQuestionClusterVectorService knowledgeQuestionClusterVectorService;

    @Autowired
    private FaqSearchClient faqSearchClient;

    @Autowired
    private KnowledgeFaqLogService knowledgeFaqLogService;

    /** {@inheritDoc} */
    @Override
    public boolean increaseFaqClickCount(Long id, Long userId, LocalDateTime updateTime)
    {
        return lambdaUpdate()
                .eq(KnowledgeQuestionCluster::getId, id)
                .eq(KnowledgeQuestionCluster::getStatus, QuestionClusterConstants.STATUS_PUBLISHED)
                .setSql("faq_click_count = COALESCE(faq_click_count, 0) + 1")
                .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                .set(KnowledgeQuestionCluster::getUpdateTime, updateTime)
                .update();
    }

    /** {@inheritDoc} */
    @Override
    public boolean increaseFaqExposureCounts(List<Long> ids)
    {
        // 没有推荐结果时无需执行空 IN 更新，按成功处理。
        if (ids == null || ids.isEmpty())
        {
            return true;
        }
        return lambdaUpdate()
                .in(KnowledgeQuestionCluster::getId, ids)
                .eq(KnowledgeQuestionCluster::getStatus, QuestionClusterConstants.STATUS_PUBLISHED)
                .setSql("exposure_count = COALESCE(exposure_count, 0) + 1")
                .update();
    }

    /** {@inheritDoc} */
    @Override
    public IPage<KnowledgeQuestionCluster> pageQuestionClusters(Page<KnowledgeQuestionCluster> page,
                                                                KnowledgeQuestionCluster query)
    {
        validateStatus(query.getStatus());
        query.setKnowledgeUnitName(trimToNull(query.getKnowledgeUnitName()));
        query.setStandardQuestion(trimToNull(query.getStandardQuestion()));
        log.debug("开始分页查询问题簇，pageNum={}，pageSize={}，hasUnitName={}，hasQuestion={}，status={}",
                page.getCurrent(), page.getSize(), query.getKnowledgeUnitName() != null,
                query.getStandardQuestion() != null, query.getStatus());
        IPage<KnowledgeQuestionCluster> result = knowledgeQuestionClusterMapper
                .selectQuestionClusterPage(page, query);
        log.debug("完成分页查询问题簇，records={}，total={}",
                result.getRecords().size(), result.getTotal());
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public IPage<KnowledgeQuestionCluster> pageKnowledgeMissing(Page<KnowledgeQuestionCluster> page,
                                                                KnowledgeQuestionCluster query)
    {
        validateStatus(query.getStatus());
        query.setKnowledgeUnitName(trimToNull(query.getKnowledgeUnitName()));
        query.setStandardQuestion(trimToNull(query.getStandardQuestion()));
        log.debug("开始分页查询知识缺失，pageNum={}，pageSize={}，hasUnitName={}，hasQuestion={}，status={}",
                page.getCurrent(), page.getSize(), query.getKnowledgeUnitName() != null,
                query.getStandardQuestion() != null, query.getStatus());
        IPage<KnowledgeQuestionCluster> result = knowledgeQuestionClusterMapper
                .selectKnowledgeMissingPage(page, query);
        log.debug("完成分页查询知识缺失，records={}，total={}",
                result.getRecords().size(), result.getTotal());
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public KnowledgeQuestionCluster getQuestionClusterDetail(Long id)
    {
        log.debug("开始查询问题簇详情，questionClusterId={}", id);
        KnowledgeQuestionCluster cluster = getRequiredQuestionCluster(id);
        KnowledgeUnit knowledgeUnit = knowledgeUnitService.getById(cluster.getKnowledgeUnitId());
        KnowledgeGroup knowledgeGroup = knowledgeGroupService.getById(cluster.getKnowledgeGroupId());
        cluster.setKnowledgeUnitName(knowledgeUnit == null ? null : knowledgeUnit.getKnowledgeUnitName());
        cluster.setKnowledgeGroupName(knowledgeGroup == null ? null : knowledgeGroup.getKnowledgeGroupName());
        if (cluster.getRecentQuestions() == null)
        {
            cluster.setRecentQuestions(Collections.emptyList());
        }
        log.debug("完成查询问题簇详情，questionClusterId={}，status={}，recentQuestionCount={}",
                id, cluster.getStatus(), cluster.getRecentQuestions().size());
        return cluster;
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, Object> createQuestionCluster(KnowledgeQuestionCluster cluster, Long userId)
    {
        normalizeAndValidateEditableFields(cluster);
        validateKnowledgeOwnership(cluster.getKnowledgeUnitId(), cluster.getKnowledgeGroupId());
        log.debug("开始手工新增问题簇，userId={}，knowledgeUnitId={}", userId, cluster.getKnowledgeUnitId());

        LocalDateTime now = LocalDateTime.now();
        // 所有状态、统计和审计字段均由服务端初始化，忽略客户端伪造值。
        cluster.setId(null);
        cluster.setStatus(QuestionClusterConstants.STATUS_ACCUMULATING);
        cluster.setAssociationCount(0L);
        cluster.setFaqClickCount(0L);
        cluster.setExposureCount(0L);
        cluster.setHelpfulCount(0L);
        cluster.setUnhelpfulCount(0L);
        cluster.setRefusalCount(0L);
        cluster.setRecentQuestions(Collections.emptyList());
        cluster.setCreateUserId(userId);
        cluster.setCreateTime(now);
        cluster.setUpdateUserId(null);
        cluster.setUpdateTime(null);
        cluster.setIsDeleted(0);
        save(cluster);

        boolean vectorSynced = true;
        try
        {
            knowledgeQuestionClusterVectorService.saveQuestionClusterVector(cluster);
        }
        catch (RuntimeException exception)
        {
            // 第一阶段没有同步任务表，向量失败不能回滚已保存的问题簇。
            vectorSynced = false;
            log.warn("问题簇已保存但向量同步失败，userId={}，questionClusterId={}，reason={}",
                    userId, cluster.getId(), exception.getClass().getSimpleName());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", cluster.getId());
        result.put("vectorSynced", vectorSynced);
        log.info("问题簇已手工新增，userId={}，questionClusterId={}，knowledgeUnitId={}，vectorSynced={}",
                userId, cluster.getId(), cluster.getKnowledgeUnitId(), vectorSynced);
        log.debug("完成手工新增问题簇，userId={}，questionClusterId={}", userId, cluster.getId());
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public void updateQuestionCluster(KnowledgeQuestionCluster input, Long userId)
    {
        if (input.getId() == null)
        {
            throw new ServiceException("问题簇 ID 不能为空");
        }
        normalizeAndValidateEditableFields(input);
        validateKnowledgeOwnership(input.getKnowledgeUnitId(), input.getKnowledgeGroupId());
        KnowledgeQuestionCluster current = getRequiredQuestionCluster(input.getId());
        boolean vectorChanged = !Objects.equals(current.getStandardQuestion(), input.getStandardQuestion())
                || !Objects.equals(current.getKnowledgeUnitId(), input.getKnowledgeUnitId())
                || !Objects.equals(current.getKnowledgeGroupId(), input.getKnowledgeGroupId());
        log.debug("开始编辑问题簇，userId={}，questionClusterId={}，status={}，vectorChanged={}",
                userId, input.getId(), current.getStatus(), vectorChanged);

        KnowledgeQuestionCluster externalCluster = copyEditableFields(input);
        if (vectorChanged)
        {
            knowledgeQuestionClusterVectorService.saveQuestionClusterVector(externalCluster);
            // 已发布问题的标准问题或知识归属变化时，ES 必须在 MySQL 前完成覆盖。
            if (Integer.valueOf(QuestionClusterConstants.STATUS_PUBLISHED).equals(current.getStatus()))
            {
                faqSearchClient.saveFaq(externalCluster);
            }
        }

        boolean updated = lambdaUpdate()
                .eq(KnowledgeQuestionCluster::getId, current.getId())
                .eq(KnowledgeQuestionCluster::getStatus, current.getStatus())
                .set(KnowledgeQuestionCluster::getStandardQuestion, input.getStandardQuestion())
                .set(KnowledgeQuestionCluster::getStandardAnswer, input.getStandardAnswer())
                .set(KnowledgeQuestionCluster::getKnowledgeUnitId, input.getKnowledgeUnitId())
                .set(KnowledgeQuestionCluster::getKnowledgeGroupId, input.getKnowledgeGroupId())
                .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                .set(KnowledgeQuestionCluster::getUpdateTime, LocalDateTime.now())
                .update();
        if (!updated)
        {
            throw new ServiceException("问题簇状态已变化，请刷新后重试");
        }
        log.info("问题簇已编辑，userId={}，questionClusterId={}，status={}",
                userId, input.getId(), current.getStatus());
        log.debug("完成编辑问题簇，userId={}，questionClusterId={}", userId, input.getId());
    }

    /** {@inheritDoc} */
    @Override
    public void removeQuestionCluster(Long id, Long userId)
    {
        KnowledgeQuestionCluster cluster = getRequiredQuestionCluster(id);
        log.debug("开始删除问题簇，userId={}，questionClusterId={}，status={}", userId, id, cluster.getStatus());
        if (Integer.valueOf(QuestionClusterConstants.STATUS_PUBLISHED).equals(cluster.getStatus()))
        {
            throw new ServiceException("已发布问题簇请先取消发布");
        }
        // 必须先删除外部向量；失败时保留 MySQL，便于管理员安全重试删除。
        knowledgeQuestionClusterVectorService.deleteQuestionClusterVector(id);
        boolean removed = lambdaUpdate()
                .eq(KnowledgeQuestionCluster::getId, id)
                .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                .set(KnowledgeQuestionCluster::getUpdateTime, LocalDateTime.now())
                .set(KnowledgeQuestionCluster::getIsDeleted, 1)
                .update();
        if (!removed)
        {
            throw new ServiceException("问题簇不存在或已删除");
        }
        log.info("问题簇已逻辑删除，userId={}，questionClusterId={}，oldStatus={}",
                userId, id, cluster.getStatus());
        log.debug("完成删除问题簇，userId={}，questionClusterId={}", userId, id);
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, Object> retryVectorSync(Long id, Long userId)
    {
        KnowledgeQuestionCluster cluster = getRequiredQuestionCluster(id);
        log.debug("开始重试问题簇向量，userId={}，questionClusterId={}", userId, id);
        knowledgeQuestionClusterVectorService.saveQuestionClusterVector(cluster);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("vectorSynced", true);
        log.info("问题簇向量同步成功，userId={}，questionClusterId={}", userId, id);
        log.debug("完成重试问题簇向量，userId={}，questionClusterId={}", userId, id);
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public String generateReferenceAnswer(Long id)
    {
        KnowledgeQuestionCluster cluster = getRequiredQuestionCluster(id);
        if (!Integer.valueOf(QuestionClusterConstants.STATUS_PENDING).equals(cluster.getStatus()))
        {
            throw new ServiceException("只有待发布问题簇可以生成参考答案");
        }
        KnowledgeUnit knowledgeUnit = validateKnowledgeOwnership(
                cluster.getKnowledgeUnitId(), cluster.getKnowledgeGroupId());
        if (trimToNull(knowledgeUnit.getDocumentId()) == null)
        {
            throw new ServiceException("知识单元缺少外部文档 ID");
        }
        String answer = externalQuestionClusterClient.generateReferenceAnswer(cluster, knowledgeUnit);
        if (answer.length() > QuestionClusterConstants.MAX_ANSWER_LENGTH)
        {
            throw new ServiceException("外部问题服务返回的参考答案过长");
        }
        log.info("问题簇参考答案生成成功，questionClusterId={}", id);
        return answer;
    }

    /** {@inheritDoc} */
    @Override
    public void publishQuestionCluster(Long id, Long userId)
    {
        KnowledgeQuestionCluster cluster = getRequiredQuestionCluster(id);
        log.debug("开始发布问题簇，userId={}，questionClusterId={}，status={}", userId, id, cluster.getStatus());
        Integer oldStatus = cluster.getStatus();
        if (!Integer.valueOf(QuestionClusterConstants.STATUS_ACCUMULATING).equals(oldStatus)
                && !Integer.valueOf(QuestionClusterConstants.STATUS_PENDING).equals(oldStatus))
        {
            throw new ServiceException("只有沉淀中或待发布问题簇可以发布");
        }
        String answer = trimToNull(cluster.getStandardAnswer());
        if (answer == null || answer.length() > QuestionClusterConstants.MAX_ANSWER_LENGTH)
        {
            throw new ServiceException("发布前请填写有效的标准答案");
        }
        validateKnowledgeOwnership(cluster.getKnowledgeUnitId(), cluster.getKnowledgeGroupId());
        faqSearchClient.saveFaq(cluster);
        boolean updated = updateStatus(id, oldStatus, QuestionClusterConstants.STATUS_PUBLISHED, userId);
        if (!updated)
        {
            throw new ServiceException("问题簇状态已变化，请刷新后重试");
        }
        log.info("问题簇已发布，userId={}，questionClusterId={}，oldStatus={}，newStatus={}",
                userId, id, oldStatus, QuestionClusterConstants.STATUS_PUBLISHED);
        log.debug("完成发布问题簇，userId={}，questionClusterId={}", userId, id);
    }

    /** {@inheritDoc} */
    @Override
    public void unpublishQuestionCluster(Long id, Long userId)
    {
        KnowledgeQuestionCluster cluster = getRequiredQuestionCluster(id);
        log.debug("开始取消发布问题簇，userId={}，questionClusterId={}，status={}", userId, id, cluster.getStatus());
        if (!Integer.valueOf(QuestionClusterConstants.STATUS_PUBLISHED).equals(cluster.getStatus()))
        {
            throw new ServiceException("只有已发布问题簇可以取消发布");
        }
        faqSearchClient.deleteFaq(id);
        boolean updated = updateStatus(id, QuestionClusterConstants.STATUS_PUBLISHED,
                QuestionClusterConstants.STATUS_PENDING, userId);
        if (!updated)
        {
            throw new ServiceException("问题簇状态已变化，请刷新后重试");
        }
        log.info("问题簇已取消发布，userId={}，questionClusterId={}，oldStatus={}，newStatus={}",
                userId, id, QuestionClusterConstants.STATUS_PUBLISHED,
                QuestionClusterConstants.STATUS_PENDING);
        log.debug("完成取消发布问题簇，userId={}，questionClusterId={}", userId, id);
    }

    /** {@inheritDoc} */
    @Override
    public List<KnowledgeFaqModels.KnowledgeFaqItem> listRecommendedFaqs(String itemName)
    {
        String normalizedItemName = trimToNull(itemName);
        // 热门推荐必须来自外部识别的明确知识单元名称。
        if (normalizedItemName == null || normalizedItemName.length() > ITEM_NAME_MAX_LENGTH)
        {
            throw new ServiceException("知识单元名称长度必须为1至128个字符");
        }
        log.debug("开始查询热门 FAQ，hasItemName={}", true);
        List<KnowledgeQuestionCluster> clusters = knowledgeQuestionClusterMapper
                .selectRecommendedFaqs(normalizedItemName, FAQ_RECOMMENDATION_LIMIT);
        // 热门推荐成功返回一次就累计一次曝光，本期不按用户、会话或时间窗口去重。
        List<Long> clusterIds = clusters.stream()
                .map(KnowledgeQuestionCluster::getId)
                .toList();
        // 曝光写入失败时不返回推荐，避免页面展示成功但统计没有累计。
        if (!increaseFaqExposureCounts(clusterIds))
        {
            throw new ServiceException("FAQ 曝光次数更新失败");
        }
        List<KnowledgeFaqModels.KnowledgeFaqItem> faqItems = clusters.stream()
                .map(this::toFaqItem)
                .toList();
        log.debug("完成查询热门 FAQ，resultCount={}，exposureCount={}",
                faqItems.size(), clusterIds.size());
        return faqItems;
    }

    /** {@inheritDoc} */
    @Override
    public List<KnowledgeFaqModels.KnowledgeFaqItem> listSuggestedFaqs(String keyword)
    {
        long startTime = System.currentTimeMillis();
        String normalizedKeyword = keyword == null ? "" : keyword.trim();
        // 超过普通问题上限的输入不能进入 ES。
        if (normalizedKeyword.length() > FAQ_KEYWORD_MAX_LENGTH)
        {
            throw new ServiceException("联想关键词不能超过500个字符");
        }
        log.debug("开始查询 FAQ 联想，keywordLength={}", normalizedKeyword.length());
        // 不足触发阈值时直接返回，避免无意义的 ES 请求。
        if (normalizedKeyword.length() < FAQ_SUGGESTION_MIN_LENGTH)
        {
            log.debug("完成查询 FAQ 联想，keywordLength={}，esHitCount=0，validCount=0，costMs={}",
                    normalizedKeyword.length(), System.currentTimeMillis() - startTime);
            return Collections.emptyList();
        }
        List<Long> candidateIds = faqSearchClient.searchFaqIds(normalizedKeyword,
                FAQ_SUGGESTION_LIMIT, FAQ_SUGGESTION_MIN_SCORE);
        // 空候选不调用 Mapper，避免生成空 IN 语句。
        if (candidateIds.isEmpty())
        {
            log.debug("完成查询 FAQ 联想，keywordLength={}，esHitCount=0，validCount=0，costMs={}",
                    normalizedKeyword.length(), System.currentTimeMillis() - startTime);
            return Collections.emptyList();
        }
        Map<Long, KnowledgeQuestionCluster> validClusterMap = new HashMap<>();
        // MySQL 是发布状态和归属的事实来源。
        for (KnowledgeQuestionCluster cluster : knowledgeQuestionClusterMapper
                .selectPublishedFaqsByIds(candidateIds))
        {
            validClusterMap.put(cluster.getId(), cluster);
        }
        List<KnowledgeFaqModels.KnowledgeFaqItem> faqItems = candidateIds.stream()
                .map(validClusterMap::get)
                .filter(Objects::nonNull)
                .map(this::toFaqItem)
                .toList();
        log.debug("完成查询 FAQ 联想，keywordLength={}，esHitCount={}，validCount={}，costMs={}",
                normalizedKeyword.length(), candidateIds.size(), faqItems.size(),
                System.currentTimeMillis() - startTime);
        return faqItems;
    }

    /** {@inheritDoc} */
    @Override
    public KnowledgeFaqModels.KnowledgeFaqAnswer getFaqAnswer(Long id, Long userId, String requestId)
    {
        log.debug("开始查询 FAQ 答案，userId={}，questionClusterId={}", userId, id);
        KnowledgeQuestionCluster cluster = id == null || id <= 0
                ? null : knowledgeQuestionClusterMapper.selectPublishedFaqById(id);
        // 不区分不存在、取消发布和归属失效，防止泄露内部状态。
        if (cluster == null)
        {
            log.warn("FAQ 点选被拒绝，userId={}，questionClusterId={}，reason=invalid",
                    userId, id);
            throw new ServiceException("该 FAQ 已失效，请刷新后重试");
        }
        KnowledgeFaqModels.KnowledgeFaqAnswer answer = new KnowledgeFaqModels.KnowledgeFaqAnswer();
        answer.setId(cluster.getId());
        answer.setStandardQuestion(cluster.getStandardQuestion());
        answer.setStandardAnswer(cluster.getStandardAnswer());
        // 只有状态和权限均通过且答案完成组装后才记录成功访问。
        knowledgeFaqLogService.enqueueKnowledgeFaqLog(requestId, userId, cluster.getId(),
                cluster.getKnowledgeUnitId(), LocalDateTime.now());
        log.info("FAQ 答案查询成功，userId={}，questionClusterId={}，knowledgeGroupId={}",
                userId, id, cluster.getKnowledgeGroupId());
        log.debug("完成查询 FAQ 答案，userId={}，questionClusterId={}", userId, id);
        return answer;
    }

    /** 将内部问题簇转为不含答案和权限字段的展示对象。 */
    private KnowledgeFaqModels.KnowledgeFaqItem toFaqItem(KnowledgeQuestionCluster cluster)
    {
        KnowledgeFaqModels.KnowledgeFaqItem item = new KnowledgeFaqModels.KnowledgeFaqItem();
        item.setId(cluster.getId());
        item.setStandardQuestion(cluster.getStandardQuestion());
        return item;
    }

    /** 查询必须存在的未删除问题簇。 */
    private KnowledgeQuestionCluster getRequiredQuestionCluster(Long id)
    {
        KnowledgeQuestionCluster cluster = id == null ? null : getById(id);
        if (cluster == null)
        {
            throw new ServiceException("问题簇不存在或已删除");
        }
        return cluster;
    }

    /** 以知识单元的真实归属为准校验知识组。 */
    private KnowledgeUnit validateKnowledgeOwnership(Long knowledgeUnitId, Long knowledgeGroupId)
    {
        KnowledgeUnit knowledgeUnit = knowledgeUnitService.getById(knowledgeUnitId);
        if (knowledgeUnit == null)
        {
            throw new ServiceException("知识单元不存在或已删除");
        }
        KnowledgeGroup knowledgeGroup = knowledgeGroupService.getById(knowledgeGroupId);
        if (knowledgeGroup == null)
        {
            throw new ServiceException("知识组不存在或已删除");
        }
        if (!knowledgeGroupId.equals(knowledgeUnit.getKnowledgeGroupId()))
        {
            throw new ServiceException("知识单元不属于所选知识组");
        }
        return knowledgeUnit;
    }

    /** 规范化并校验可编辑字段，防止绕过 Controller 直接调用时写入非法值。 */
    private void normalizeAndValidateEditableFields(KnowledgeQuestionCluster cluster)
    {
        if (cluster == null)
        {
            throw new ServiceException("问题簇参数不能为空");
        }
        String question = trimToNull(cluster.getStandardQuestion());
        String answer = trimToNull(cluster.getStandardAnswer());
        if (question == null || question.length() > QuestionClusterConstants.MAX_QUESTION_LENGTH)
        {
            throw new ServiceException("标准问题长度必须为1至200个字符");
        }
        if (answer != null && answer.length() > QuestionClusterConstants.MAX_ANSWER_LENGTH)
        {
            throw new ServiceException("标准答案不能超过5000个字符");
        }
        if (cluster.getKnowledgeUnitId() == null || cluster.getKnowledgeUnitId() <= 0
                || cluster.getKnowledgeGroupId() == null || cluster.getKnowledgeGroupId() <= 0)
        {
            throw new ServiceException("知识组和知识单元不能为空");
        }
        cluster.setStandardQuestion(question);
        cluster.setStandardAnswer(answer);
    }

    /** 验证可选状态查询值。 */
    private void validateStatus(Integer status)
    {
        if (status != null && status != QuestionClusterConstants.STATUS_ACCUMULATING
                && status != QuestionClusterConstants.STATUS_PENDING
                && status != QuestionClusterConstants.STATUS_PUBLISHED)
        {
            throw new ServiceException("问题簇状态不正确");
        }
    }

    /** 为外部调用创建只包含可信可编辑字段的问题簇副本。 */
    private KnowledgeQuestionCluster copyEditableFields(KnowledgeQuestionCluster input)
    {
        KnowledgeQuestionCluster cluster = new KnowledgeQuestionCluster();
        cluster.setId(input.getId());
        cluster.setStandardQuestion(input.getStandardQuestion());
        cluster.setStandardAnswer(input.getStandardAnswer());
        cluster.setKnowledgeUnitId(input.getKnowledgeUnitId());
        cluster.setKnowledgeGroupId(input.getKnowledgeGroupId());
        return cluster;
    }

    /** 使用旧状态条件完成发布状态转换。 */
    private boolean updateStatus(Long id, int oldStatus, int newStatus, Long userId)
    {
        return lambdaUpdate()
                .eq(KnowledgeQuestionCluster::getId, id)
                .eq(KnowledgeQuestionCluster::getStatus, oldStatus)
                .set(KnowledgeQuestionCluster::getStatus, newStatus)
                .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                .set(KnowledgeQuestionCluster::getUpdateTime, LocalDateTime.now())
                .update();
    }

    /** 去除首尾空格并将空字符串转换为 null。 */
    private String trimToNull(String value)
    {
        if (value == null)
        {
            return null;
        }
        String trimmedValue = value.trim();
        return trimmedValue.isEmpty() ? null : trimmedValue;
    }
}
