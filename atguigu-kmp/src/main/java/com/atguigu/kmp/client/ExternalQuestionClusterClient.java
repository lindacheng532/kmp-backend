package com.atguigu.kmp.client;

import com.atguigu.kmp.config.KmpConfig;
import com.atguigu.kmp.dto.ExternalQuestionClusterModels;
import com.atguigu.kmp.dto.ExternalQuestionClusterModels.*;
import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.atguigu.kmp.entity.KnowledgeUnit;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.UUID;

/**
 * 外部问题簇接口客户端，负责 Milvus 向量和参考答案调用。
 */
@Slf4j
@Component
public class ExternalQuestionClusterClient
{
    @Autowired
    @Qualifier("questionClusterRestClient")
    private RestClient restClient;

    @Autowired
    private KmpConfig kmpConfig;

    /**
     * 按问题簇 ID 幂等覆盖标准问题向量。
     *
     * @param cluster 问题簇
     * @return 请求 ID
     */
    public String saveVector(KnowledgeQuestionCluster cluster)
    {
        ensureConfigured();
        String requestId = UUID.randomUUID().toString();
        ExternalQuestionClusterModels.VectorSaveRequest request = new VectorSaveRequest();
        request.setRequestId(requestId);
        request.setStandardQuestion(cluster.getStandardQuestion());
        log.debug("开始同步问题簇向量，questionClusterId={}，requestId={}", cluster.getId(), requestId);
        try
        {
            ExternalResponse<VectorSaveResult> response = restClient.put()
                    .uri("/internal/question-clusters/{questionClusterId}/vector", cluster.getId())
                    .body(request)
                    .retrieve()
                    .body(new ParameterizedTypeReference<ExternalResponse<VectorSaveResult>>() { });
            VectorSaveResult result = response == null ? null : response.getData();
            // 外部返回必须同时满足业务成功、ID 一致和向量已保存，避免接受半成功响应。
            if (response == null || !Integer.valueOf(0).equals(response.getCode())
                    || result == null || !cluster.getId().equals(result.getQuestionClusterId())
                    || !Boolean.TRUE.equals(result.getVectorSaved()))
            {
                throw protocolException("向量保存", cluster.getId(), requestId);
            }
            log.debug("完成同步问题簇向量，questionClusterId={}，requestId={}", cluster.getId(), requestId);
            return requestId;
        }
        catch (RestClientResponseException | ResourceAccessException exception)
        {
            throw unavailableException("向量保存", cluster.getId(), requestId, exception);
        }
    }

    /**
     * 幂等删除问题簇向量。
     *
     * @param questionClusterId 问题簇 ID
     */
    public void deleteVector(Long questionClusterId)
    {
        ensureConfigured();
        String requestId = UUID.randomUUID().toString();
        log.debug("开始删除问题簇向量，questionClusterId={}，requestId={}", questionClusterId, requestId);
        try
        {
            ExternalResponse<VectorDeleteResult> response = restClient.delete()
                    .uri(uriBuilder -> uriBuilder
                            .path("/internal/question-clusters/{questionClusterId}/vector")
                            .queryParam("requestId", requestId)
                            .build(questionClusterId))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ExternalResponse<VectorDeleteResult>>() { });
            VectorDeleteResult result = response == null ? null : response.getData();
            // 删除接口以 deleted=true 表示目标不存在或已被删除，便于管理员安全重试。
            if (response == null || !Integer.valueOf(0).equals(response.getCode())
                    || result == null || !questionClusterId.equals(result.getQuestionClusterId())
                    || !Boolean.TRUE.equals(result.getDeleted()))
            {
                throw protocolException("向量删除", questionClusterId, requestId);
            }
            log.debug("完成删除问题簇向量，questionClusterId={}，requestId={}", questionClusterId, requestId);
        }
        catch (RestClientResponseException | ResourceAccessException exception)
        {
            throw unavailableException("向量删除", questionClusterId, requestId, exception);
        }
    }

    /**
     * 根据标准问题和知识单元文档生成参考答案。
     *
     * @param cluster 问题簇
     * @param knowledgeUnit 知识单元
     * @return 参考答案
     */
    public String generateReferenceAnswer(KnowledgeQuestionCluster cluster, KnowledgeUnit knowledgeUnit)
    {
        ensureConfigured();
        String requestId = UUID.randomUUID().toString();
        ReferenceAnswerRequest request = new ReferenceAnswerRequest();
        request.setRequestId(requestId);
        request.setQuestionClusterId(cluster.getId());
        request.setStandardQuestion(cluster.getStandardQuestion());
        request.setDocumentId(knowledgeUnit.getDocumentId());
        log.debug("开始生成问题簇参考答案，questionClusterId={}，requestId={}", cluster.getId(), requestId);
        try
        {
            ExternalResponse<ReferenceAnswerResult> response = restClient.post()
                    .uri("/internal/question-clusters/reference-answer")
                    .body(request)
                    .retrieve()
                    .body(new ParameterizedTypeReference<ExternalResponse<ReferenceAnswerResult>>() { });
            ReferenceAnswerResult result = response == null ? null : response.getData();
            String answer = result == null ? null : trimToNull(result.getReferenceAnswer());
            if (response == null || !Integer.valueOf(0).equals(response.getCode()) || answer == null)
            {
                throw protocolException("参考答案生成", cluster.getId(), requestId);
            }
            log.debug("完成生成问题簇参考答案，questionClusterId={}，requestId={}", cluster.getId(), requestId);
            return answer;
        }
        catch (RestClientResponseException | ResourceAccessException exception)
        {
            throw unavailableException("参考答案生成", cluster.getId(), requestId, exception);
        }
    }

    /** 未配置外部地址时不发起请求。 */
    private void ensureConfigured()
    {
        if (kmpConfig.getQuestionClusterExternalBaseUrl() == null
                || kmpConfig.getQuestionClusterExternalBaseUrl().isBlank())
        {
            throw new ServiceException("外部问题服务未配置");
        }
    }

    /** 生成不泄露外部响应正文的协议错误。 */
    private ServiceException protocolException(String operation, Long questionClusterId, String requestId)
    {
        log.warn("外部问题簇响应不符合协议，questionClusterId={}，requestId={}，operation={}",
                questionClusterId, requestId, operation);
        return new ServiceException("外部问题服务返回结果不正确");
    }

    /** 统一转换外部 HTTP、连接和超时异常。 */
    private ServiceException unavailableException(String operation, Long questionClusterId,
            String requestId, Exception exception)
    {
        Integer statusCode = exception instanceof RestClientResponseException responseException
                ? responseException.getStatusCode().value() : null;
        log.warn("外部问题簇调用失败，questionClusterId={}，requestId={}，operation={}，httpStatus={}，reason={}",
                questionClusterId, requestId, operation, statusCode, exception.getClass().getSimpleName());
        return new ServiceException("外部问题服务暂时不可用");
    }

    /** 去除答案首尾空格并将空串转为 null。 */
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