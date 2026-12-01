package com.atguigu.kmp.client;

import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.atguigu.kmp.dto.KnowledgeQwenRerankerModels;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.util.*;

/**
 * 百炼 qwen-reranker 客户端。
 */
@Slf4j
@Component
public class KnowledgeQwenRerankerClient
{
    private final RestClient restClient;
    private final String apiKey;
    private final String path;
    private final String model;

    public KnowledgeQwenRerankerClient(@Qualifier("qwenRestClientBuilder") RestClient.Builder builder,
                                       @Value("${kmp.qwen.base-url:https://dashscope.aliyuncs.com}") String baseUrl,
                                       @Value("${kmp.qwen.api-key:}") String apiKey,
                                       @Value("${kmp.qwen.reranker-path}") String path,
                                       @Value("${kmp.qwen.reranker-model:qwen3-rerank}") String model)
    {
        this.restClient = builder.baseUrl(baseUrl).build();
        this.apiKey = apiKey;
        this.path = path;
        this.model = model;
    }

    /**
     * 对不超过二十个候选标准问题重排。
     *
     * @param query 改写后的用户问题
     * @param candidates MySQL 回查后的有效候选
     * @return 分数降序候选
     */
    public List<KnowledgeQwenRerankerModels.RankedCandidate> rerank(
            String query, List<KnowledgeQuestionCluster> candidates)
    {
        if (candidates == null || candidates.isEmpty() || candidates.size() > 20)
        {
            throw new ServiceException("重排候选数量不正确");
        }
        if (apiKey == null || apiKey.isBlank())
        {
            throw new ServiceException("未配置百炼 API Key");
        }
        KnowledgeQwenRerankerModels.Request request = new KnowledgeQwenRerankerModels.Request();
        request.setModel(model);
        KnowledgeQwenRerankerModels.Input input = new KnowledgeQwenRerankerModels.Input();
        input.setQuery(query);
        input.setDocuments(candidates.stream().map(KnowledgeQuestionCluster::getStandardQuestion).toList());
        request.setInput(input);
        KnowledgeQwenRerankerModels.Parameters parameters = new KnowledgeQwenRerankerModels.Parameters();
        parameters.setTopN(candidates.size());
        parameters.setInstruct("Retrieve semantically similar text.");
        request.setParameters(parameters);
        log.debug("开始问题候选重排，candidateCount={}，queryLength={}", candidates.size(), query.length());

        KnowledgeQwenRerankerModels.Response response;
        try
        {
            response = restClient.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(request).retrieve().body(KnowledgeQwenRerankerModels.Response.class);
        }
        catch (RestClientResponseException exception)
        {
            throw translateResponseException(exception);
        }
        catch (RuntimeException exception)
        {
            log.warn("问题候选重排调用失败，reason={}", exception.getClass().getSimpleName());
            throw new ServiceException("问题候选重排失败");
        }
        if (response == null || response.getCode() != null || response.getOutput() == null
                || response.getOutput().getResults() == null || response.getOutput().getResults().isEmpty())
        {
            throw new ServiceException("问题候选重排结果无效");
        }
        List<KnowledgeQwenRerankerModels.RankedCandidate> rankedCandidates = new ArrayList<>();
        Set<Integer> indexes = new HashSet<>();
        // 返回下标必须唯一且可准确映射到原候选，避免关联错误的问题簇。
        for (KnowledgeQwenRerankerModels.Result result : response.getOutput().getResults())
        {
            Integer index = result.getIndex();
            BigDecimal score = result.getRelevanceScore();
            if (index == null || index < 0 || index >= candidates.size() || !indexes.add(index)
                    || score == null || score.compareTo(BigDecimal.ZERO) < 0
                    || score.compareTo(BigDecimal.ONE) > 0)
            {
                throw new ServiceException("问题候选重排结果无效");
            }
            KnowledgeQwenRerankerModels.RankedCandidate ranked =
                    new KnowledgeQwenRerankerModels.RankedCandidate();
            ranked.setCandidate(candidates.get(index));
            ranked.setScore(score);
            rankedCandidates.add(ranked);
        }
        rankedCandidates.sort(Comparator.comparing(
                KnowledgeQwenRerankerModels.RankedCandidate::getScore).reversed());
        log.debug("完成问题候选重排，resultCount={}", rankedCandidates.size());
        return rankedCandidates;
    }

    /** 将百炼 HTTP 错误转换为脱敏业务异常，并保留排障所需的请求标识。 */
    private ServiceException translateResponseException(RestClientResponseException exception)
    {
        String errorCode = null;
        String requestId = null;
        try
        {
            KnowledgeQwenRerankerModels.Response errorResponse =
                    exception.getResponseBodyAs(KnowledgeQwenRerankerModels.Response.class);
            // 百炼错误响应只提取稳定的错误码和请求 ID，避免把上游响应原文落入日志。
            if (errorResponse != null)
            {
                errorCode = errorResponse.getCode();
                requestId = errorResponse.getRequestId();
            }
        }
        catch (RuntimeException parseException)
        {
            log.debug("解析问题候选重排错误响应失败，reason={}",
                    parseException.getClass().getSimpleName());
        }
        log.warn("问题候选重排调用失败，httpStatus={}，errorCode={}，requestId={}",
                exception.getStatusCode().value(), errorCode, requestId);
        return new ServiceException("问题候选重排失败");
    }
}
