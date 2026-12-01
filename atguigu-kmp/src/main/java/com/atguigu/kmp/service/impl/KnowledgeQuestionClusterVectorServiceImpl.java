package com.atguigu.kmp.service.impl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import com.atguigu.kmp.client.KnowledgeQwenEmbeddingClient;
import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.atguigu.kmp.entity.KnowledgeUnit;
import com.atguigu.kmp.service.KnowledgeQuestionClusterService;
import com.atguigu.kmp.service.KnowledgeQuestionClusterVectorService;
import com.atguigu.kmp.service.KnowledgeUnitService;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.ruoyi.common.exception.ServiceException;

import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.MutationResult;
import io.milvus.grpc.SearchResults;
import io.milvus.param.MetricType;
import io.milvus.param.R;
import io.milvus.param.dml.DeleteParam;
import io.milvus.param.dml.SearchParam;
import io.milvus.param.dml.UpsertParam;
import io.milvus.response.SearchResultsWrapper;
import lombok.extern.slf4j.Slf4j;

/**
 * 自定义 kmp_question_cluster Collection 的向量实现。
 */
@Slf4j
@Service
public class KnowledgeQuestionClusterVectorServiceImpl
        implements KnowledgeQuestionClusterVectorService
{
    @Autowired
    private MilvusServiceClient milvusServiceClient;

    @Autowired
    private KnowledgeQwenEmbeddingClient embeddingClient;

    @Autowired
    private KnowledgeUnitService knowledgeUnitService;

    @Autowired
    @Lazy
    private KnowledgeQuestionClusterService knowledgeQuestionClusterService;

    @Value("${kmp.milvus.collection-name:kmp_question_cluster}")
    private String collectionName;

    @Value("${kmp.milvus.embedding-dimension:1024}")
    private int embeddingDimension;

    /** {@inheritDoc} */
    @Override
    public void saveQuestionClusterVector(KnowledgeQuestionCluster cluster)
    {
        if (cluster == null || cluster.getId() == null || cluster.getKnowledgeUnitId() == null)
        {
            throw new ServiceException("问题簇向量参数不完整");
        }
        KnowledgeUnit unit = knowledgeUnitService.getById(cluster.getKnowledgeUnitId());
        if (unit == null || unit.getKnowledgeUnitName() == null || unit.getKnowledgeUnitName().isBlank())
        {
            throw new ServiceException("知识单元不存在或名称为空");
        }
        String itemName = unit.getKnowledgeUnitName().trim();
        float[] embedding = embeddingClient.embed(cluster.getStandardQuestion());
        JSONObject row = new JSONObject();
        row.put("question_cluster_id", cluster.getId());
        row.put("knowledge_unit_id", cluster.getKnowledgeUnitId());
        row.put("item_name", itemName);
        JSONArray vector = new JSONArray();
        // 向量仅作为 Milvus 字段写入，禁止进入日志或 MySQL。
        for (float value : embedding)
        {
            vector.add(value);
        }
        row.put("embedding", vector);
        log.debug("开始写入问题簇向量，questionClusterId={}，knowledgeUnitId={}",
                cluster.getId(), cluster.getKnowledgeUnitId());
        R<MutationResult> response;
        try
        {
            response = milvusServiceClient.upsert(UpsertParam.newBuilder()
                    .withCollectionName(collectionName).withRows(Collections.singletonList(row)).build());
        }
        catch (RuntimeException exception)
        {
            throw new ServiceException("问题簇向量写入失败");
        }
        checkResponse(response, "问题簇向量写入失败");
        log.info("问题簇向量写入成功，questionClusterId={}，knowledgeUnitId={}",
                cluster.getId(), cluster.getKnowledgeUnitId());
    }

    /** {@inheritDoc} */
    @Override
    public void deleteQuestionClusterVector(Long questionClusterId)
    {
        if (questionClusterId == null)
        {
            return;
        }
        R<MutationResult> response;
        try
        {
            response = milvusServiceClient.delete(DeleteParam.newBuilder()
                    .withCollectionName(collectionName)
                    .withExpr("question_cluster_id == " + questionClusterId).build());
        }
        catch (RuntimeException exception)
        {
            throw new ServiceException("问题簇向量删除失败");
        }
        checkResponse(response, "问题簇向量删除失败");
        log.info("问题簇向量删除完成，questionClusterId={}", questionClusterId);
    }

    /** {@inheritDoc} */
    @Override
    public List<KnowledgeQuestionCluster> searchCandidates(String rewrittenQuestion,
            String itemName, Long knowledgeUnitId, int topK)
    {
        KnowledgeUnit unit = knowledgeUnitService.getById(knowledgeUnitId);
        if (unit == null || unit.getKnowledgeUnitName() == null
                || !unit.getKnowledgeUnitName().trim().equals(itemName == null ? null : itemName.trim()))
        {
            throw new ServiceException("知识单元名称与归属不一致");
        }
        float[] embedding = embeddingClient.embed(rewrittenQuestion);
        List<Float> vector = new ArrayList<>(embeddingDimension);
        // Milvus SDK 的搜索向量使用装箱 List，维度必须保持固定。
        for (float value : embedding)
        {
            vector.add(value);
        }
        String expression = "knowledge_unit_id == " + knowledgeUnitId
                + " && item_name == \"" + escapeExpression(itemName.trim()) + "\"";
        R<SearchResults> response;
        try
        {
            response = milvusServiceClient.search(SearchParam.newBuilder()
                    .withCollectionName(collectionName).withVectorFieldName("embedding")
                    .withMetricType(MetricType.COSINE).withTopK(topK).withExpr(expression)
                    .withOutFields(Collections.singletonList("question_cluster_id"))
                    .withVectors(Collections.singletonList(vector)).build());
        }
        catch (RuntimeException exception)
        {
            throw new ServiceException("问题簇向量召回失败");
        }
        checkResponse(response, "问题簇向量召回失败");
        List<SearchResultsWrapper.IDScore> idScores =
                new SearchResultsWrapper(response.getData().getResults()).getIDScore(0);
        if (idScores == null || idScores.isEmpty())
        {
            return Collections.emptyList();
        }
        List<Long> candidateIds = idScores.stream().map(SearchResultsWrapper.IDScore::getLongID).toList();
        List<KnowledgeQuestionCluster> clusters = knowledgeQuestionClusterService.listByIds(candidateIds);
        Map<Long, KnowledgeQuestionCluster> clusterMap = new HashMap<>();
        // MySQL 是归属与有效性的事实来源，Milvus 脏数据在此被忽略。
        for (KnowledgeQuestionCluster cluster : clusters)
        {
            if (Objects.equals(knowledgeUnitId, cluster.getKnowledgeUnitId()))
            {
                clusterMap.put(cluster.getId(), cluster);
            }
        }
        List<KnowledgeQuestionCluster> ordered = candidateIds.stream()
                .map(clusterMap::get).filter(Objects::nonNull).toList();
        log.debug("完成问题簇向量召回，knowledgeUnitId={}，milvusCount={}，validCount={}",
                knowledgeUnitId, candidateIds.size(), ordered.size());
        return ordered;
    }

    /** 转义 Milvus 字符串表达式中的反斜杠和双引号。 */
    private String escapeExpression(String value)
    {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** 将 SDK 错误转换为不泄露连接信息的业务异常。 */
    private void checkResponse(R<?> response, String message)
    {
        if (response == null || response.getStatus() != R.Status.Success.getCode())
        {
            throw new ServiceException(message);
        }
    }
}
