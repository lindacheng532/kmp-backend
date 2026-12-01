package com.atguigu.kmp.service;

import com.atguigu.kmp.entity.KnowledgeQuestionCluster;

import java.util.List;

/**
 * 问题簇 Milvus 向量维护与召回服务。
 */
public interface KnowledgeQuestionClusterVectorService
{
    /** 按问题簇主键幂等写入向量。 */
    void saveQuestionClusterVector(KnowledgeQuestionCluster cluster);

    /** 按问题簇主键幂等删除向量。 */
    void deleteQuestionClusterVector(Long questionClusterId);

    /** 按知识单元 ID 和规范名称双重过滤召回候选。 */
    List<KnowledgeQuestionCluster> searchCandidates(
            String rewrittenQuestion, String itemName, Long knowledgeUnitId, int topK);
}
