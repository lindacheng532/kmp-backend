package com.atguigu.kmp.service;

import com.atguigu.kmp.dto.KnowledgeFaqModels;
import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 问题簇业务服务。
 */
public interface KnowledgeQuestionClusterService extends IService<KnowledgeQuestionCluster>
{
    /** 原子增加已发布 FAQ 的点选次数。 */
    boolean increaseFaqClickCount(Long id, Long userId, LocalDateTime updateTime);

    /** 批量增加本次成功返回的热门 FAQ 曝光次数。 */
    boolean increaseFaqExposureCounts(List<Long> ids);

    /** 分页查询问题簇。 */
    IPage<KnowledgeQuestionCluster> pageQuestionClusters(Page<KnowledgeQuestionCluster> page,
                                                         KnowledgeQuestionCluster query);

    /** 分页查询存在无帮助或资料缺失拒答的问题簇。 */
    IPage<KnowledgeQuestionCluster> pageKnowledgeMissing(Page<KnowledgeQuestionCluster> page,
                                                         KnowledgeQuestionCluster query);

    /** 查询问题簇详情。 */
    KnowledgeQuestionCluster getQuestionClusterDetail(Long id);

    /** 手工创建问题簇并尝试同步向量。 */
    Map<String, Object> createQuestionCluster(KnowledgeQuestionCluster cluster, Long userId);

    /** 按白名单编辑问题簇。 */
    void updateQuestionCluster(KnowledgeQuestionCluster cluster, Long userId);

    /** 删除未发布问题簇。 */
    void removeQuestionCluster(Long id, Long userId);

    /** 重试同步标准问题向量。 */
    Map<String, Object> retryVectorSync(Long id, Long userId);

    /** 调用外部知识库生成参考答案但不保存。 */
    String generateReferenceAnswer(Long id);

    /** 发布沉淀中或待发布问题簇。 */
    void publishQuestionCluster(Long id, Long userId);

    /** 取消发布已发布问题簇。 */
    void unpublishQuestionCluster(Long id, Long userId);

    /** 查询当前知识单元的热门 FAQ。 */
    List<KnowledgeFaqModels.KnowledgeFaqItem> listRecommendedFaqs(String itemName);

    /** 根据输入内容查询 FAQ 联想。 */
    List<KnowledgeFaqModels.KnowledgeFaqItem> listSuggestedFaqs(String keyword);

    /** 校验问题簇状态和数据权限后返回 FAQ 答案。 */
    KnowledgeFaqModels.KnowledgeFaqAnswer getFaqAnswer(Long id, Long userId, String requestId);
}