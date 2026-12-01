package com.atguigu.kmp.client;

import com.atguigu.kmp.dto.KnowledgeQwenEmbeddingModels;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Collections;

/**
 * 百炼 text-embedding-v4 客户端。
 */
@Slf4j
@Component
public class KnowledgeQwenEmbeddingClient
{
    private final RestClient restClient;
    private final String apiKey;
    private final String path;
    private final String model;
    private final int dimension;

    public KnowledgeQwenEmbeddingClient(@Qualifier("qwenRestClientBuilder") RestClient.Builder builder,
            @Value("${kmp.qwen.base-url:https://dashscope.aliyuncs.com}") String baseUrl,
            @Value("${kmp.qwen.api-key:}") String apiKey,
            @Value("${kmp.qwen.embedding-path}") String path,
            @Value("${kmp.qwen.embedding-model:text-embedding-v4}") String model,
            @Value("${kmp.qwen.embedding-dimension:1024}") int dimension)
    {
        this.restClient = builder.baseUrl(baseUrl).build();
        this.apiKey = apiKey;
        this.path = path;
        this.model = model;
        this.dimension = dimension;
    }

    /**
     * 为单段文本生成固定维度稠密向量。
     *
     * @param text 待向量化文本
     * @return 浮点向量
     */
    public float[] embed(String text)
    {
        if (text == null || text.isBlank())
        {
            throw new ServiceException("向量化文本不能为空");
        }
        if (apiKey == null || apiKey.isBlank())
        {
            throw new ServiceException("未配置百炼 API Key");
        }
        log.debug("开始生成问题向量，textLength={}，dimension={}", text.length(), dimension);
        KnowledgeQwenEmbeddingModels.Request request = new KnowledgeQwenEmbeddingModels.Request();
        request.setModel(model);
        KnowledgeQwenEmbeddingModels.Input input = new KnowledgeQwenEmbeddingModels.Input();
        input.setTexts(Collections.singletonList(text));
        request.setInput(input);
        KnowledgeQwenEmbeddingModels.Parameters parameters = new KnowledgeQwenEmbeddingModels.Parameters();
        parameters.setDimension(dimension);
        parameters.setOutputType("dense");
        request.setParameters(parameters);

        KnowledgeQwenEmbeddingModels.Response response;
        try
        {
            response = restClient.post().uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(request).retrieve().body(KnowledgeQwenEmbeddingModels.Response.class);
        }
        catch (RuntimeException exception)
        {
            throw new ServiceException("问题向量生成失败");
        }
        if (response == null || response.getCode() != null || response.getOutput() == null
                || response.getOutput().getEmbeddings() == null
                || response.getOutput().getEmbeddings().size() != 1)
        {
            throw new ServiceException("问题向量服务返回结果无效");
        }
        KnowledgeQwenEmbeddingModels.Embedding embedding = response.getOutput().getEmbeddings().get(0);
        if (!Integer.valueOf(0).equals(embedding.getTextIndex()) || embedding.getEmbedding() == null
                || embedding.getEmbedding().size() != dimension)
        {
            throw new ServiceException("问题向量维度不正确");
        }
        float[] vector = new float[dimension];
        for (int index = 0; index < dimension; index++)
        {
            Float value = embedding.getEmbedding().get(index);
            if (value == null || !Float.isFinite(value))
            {
                throw new ServiceException("问题向量包含无效数值");
            }
            vector[index] = value;
        }
        log.debug("完成生成问题向量，dimension={}", dimension);
        return vector;
    }
}
