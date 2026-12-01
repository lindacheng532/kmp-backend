package com.atguigu.kmp.client;

import com.atguigu.kmp.config.KmpConfig;
import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.*;

/**
 * FAQ Elasticsearch 文档客户端。
 */
@Slf4j
@Component
public class FaqSearchClient
{
    @Autowired
    @Qualifier("faqSearchRestClient")
    private RestClient restClient;

    @Autowired
    private KmpConfig kmpConfig;

    /**
     * 按标准问题搜索 FAQ 问题簇 ID，保留 Elasticsearch 相关度顺序。
     *
     * @param keyword 已规范化的搜索关键词
     * @param limit 最大返回数
     * @param minScore 最低相关度
     * @return 按 ES 顺序去重的问题簇 ID
     */
    public List<Long> searchFaqIds(String keyword, int limit, double minScore)
    {
        ensureConfiguredForSearch();
        long startTime = System.currentTimeMillis();
        Map<String, Object> matchOptions = new LinkedHashMap<>();
        matchOptions.put("query", keyword);
        Map<String, Object> match = new LinkedHashMap<>();
        match.put("standard_question", matchOptions);
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("match", match);
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("size", limit);
        requestBody.put("_source", List.of("question_cluster_id"));
        requestBody.put("min_score", minScore);
        requestBody.put("query", query);
        log.debug("开始搜索 FAQ 联想，keywordLength={}，limit={}，minScore={}",
                keyword.length(), limit, minScore);
        try
        {
            Map<?, ?> response = restClient.post()
                    .uri("/{indexName}/_search", kmpConfig.getFaqSearchIndexName())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(Map.class);
            List<Long> questionClusterIds = parseQuestionClusterIds(response);
            log.debug("完成搜索 FAQ 联想，keywordLength={}，hitCount={}，costMs={}",
                    keyword.length(), questionClusterIds.size(), System.currentTimeMillis() - startTime);
            return questionClusterIds;
        }
        catch (RestClientResponseException | ResourceAccessException exception)
        {
            throw searchUnavailableException(exception, startTime);
        }
        catch (RuntimeException exception)
        {
            throw searchUnavailableException(exception, startTime);
        }
    }

    /**
     * 创建或覆盖 FAQ 联想文档。
     *
     * @param cluster 已校验的问题簇
     */
    public void saveFaq(KnowledgeQuestionCluster cluster)
    {
        ensureConfigured();
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("question_cluster_id", cluster.getId());
        document.put("standard_question", cluster.getStandardQuestion());
        log.debug("开始写入 FAQ 搜索文档，questionClusterId={}", cluster.getId());
        try
        {
            Map<?, ?> response = restClient.put()
                    .uri("/{indexName}/_doc/{questionClusterId}",
                            kmpConfig.getFaqSearchIndexName(), cluster.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(document)
                    .retrieve()
                    .body(Map.class);
            String result = response == null ? null : String.valueOf(response.get("result"));
            if (!"created".equals(result) && !"updated".equals(result))
            {
                log.warn("FAQ 搜索写入响应不符合协议，questionClusterId={}", cluster.getId());
                throw new ServiceException("FAQ 搜索服务返回结果不正确");
            }
            log.debug("完成写入 FAQ 搜索文档，questionClusterId={}，result={}", cluster.getId(), result);
        }
        catch (RestClientResponseException | ResourceAccessException exception)
        {
            throw unavailableException("写入", cluster.getId(), exception);
        }
    }

    /**
     * 幂等删除 FAQ 联想文档，404 表示目标已不存在。
     *
     * @param questionClusterId 问题簇 ID
     */
    public void deleteFaq(Long questionClusterId)
    {
        ensureConfigured();
        log.debug("开始删除 FAQ 搜索文档，questionClusterId={}", questionClusterId);
        try
        {
            restClient.delete()
                    .uri("/{indexName}/_doc/{questionClusterId}",
                            kmpConfig.getFaqSearchIndexName(), questionClusterId)
                    .retrieve()
                    .toBodilessEntity();
            log.debug("完成删除 FAQ 搜索文档，questionClusterId={}", questionClusterId);
        }
        catch (RestClientResponseException exception)
        {
            // ES 删除不存在文档时可能返回404，按幂等成功处理。
            if (exception.getStatusCode().value() == 404)
            {
                log.debug("FAQ 搜索文档已不存在，questionClusterId={}", questionClusterId);
                return;
            }
            throw unavailableException("删除", questionClusterId, exception);
        }
        catch (ResourceAccessException exception)
        {
            throw unavailableException("删除", questionClusterId, exception);
        }
    }

    /** 校验 ES 地址和索引配置。 */
    private void ensureConfigured()
    {
        if (kmpConfig.getFaqSearchBaseUrl() == null || kmpConfig.getFaqSearchBaseUrl().isBlank()
                || kmpConfig.getFaqSearchIndexName() == null || kmpConfig.getFaqSearchIndexName().isBlank())
        {
            throw new ServiceException("FAQ 搜索服务未配置");
        }
    }

    /** 联想搜索对配置缺失也使用统一的可用性提示。 */
    private void ensureConfiguredForSearch()
    {
        // 搜索配置是运行环境能力，不向普通用户暴露具体缺失项。
        if (kmpConfig.getFaqSearchBaseUrl() == null || kmpConfig.getFaqSearchBaseUrl().isBlank()
                || kmpConfig.getFaqSearchIndexName() == null || kmpConfig.getFaqSearchIndexName().isBlank())
        {
            log.warn("FAQ 搜索调用失败，operation=联想，reason=NotConfigured");
            throw new ServiceException("FAQ 搜索服务暂时不可用");
        }
    }

    /** 解析 ES 命中结果，只接受正整数 ID 并保留首次出现顺序。 */
    private List<Long> parseQuestionClusterIds(Map<?, ?> response)
    {
        Object hitsContainer = response == null ? null : response.get("hits");
        if (!(hitsContainer instanceof Map<?, ?> hitsMap)
                || !(hitsMap.get("hits") instanceof List<?> hitList))
        {
            throw new IllegalStateException("Elasticsearch hits structure is invalid");
        }
        Set<Long> orderedIds = new LinkedHashSet<>();
        // ES 返回顺序就是相关度顺序，只做过滤和去重。
        for (Object hit : hitList)
        {
            if (!(hit instanceof Map<?, ?> hitMap)
                    || !(hitMap.get("_source") instanceof Map<?, ?> source))
            {
                throw new IllegalStateException("Elasticsearch hit structure is invalid");
            }
            Long questionClusterId = toPositiveLong(source.get("question_cluster_id"));
            // 非法 ID 不能进入 MySQL IN 查询，但不影响其他合法命中。
            if (questionClusterId != null)
            {
                orderedIds.add(questionClusterId);
            }
        }
        return new ArrayList<>(orderedIds);
    }

    /** 将 ES 数字字段转为正整数 ID。 */
    private Long toPositiveLong(Object value)
    {
        if (!(value instanceof Number number))
        {
            return null;
        }
        long longValue = number.longValue();
        double doubleValue = number.doubleValue();
        return longValue > 0 && Double.isFinite(doubleValue) && doubleValue == longValue
                ? longValue : null;
    }

    /** 将联想搜索异常转换为脱敏业务提示。 */
    private ServiceException searchUnavailableException(Exception exception, long startTime)
    {
        Integer statusCode = exception instanceof RestClientResponseException responseException
                ? responseException.getStatusCode().value() : null;
        log.warn("FAQ 搜索调用失败，operation=联想，httpStatus={}，reason={}，costMs={}",
                statusCode, exception.getClass().getSimpleName(), System.currentTimeMillis() - startTime);
        return new ServiceException("FAQ 搜索服务暂时不可用");
    }

    /** 将 ES 异常转换为脱敏业务提示。 */
    private ServiceException unavailableException(String operation, Long questionClusterId,
            Exception exception)
    {
        Integer statusCode = exception instanceof RestClientResponseException responseException
                ? responseException.getStatusCode().value() : null;
        log.warn("FAQ 搜索调用失败，questionClusterId={}，operation={}，httpStatus={}，reason={}",
                questionClusterId, operation, statusCode, exception.getClass().getSimpleName());
        return new ServiceException("FAQ 搜索服务暂时不可用");
    }
}
