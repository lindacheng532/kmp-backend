package com.atguigu.kmp.config;

import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.DataType;
import io.milvus.param.ConnectParam;
import io.milvus.param.IndexType;
import io.milvus.param.MetricType;
import io.milvus.param.R;
import io.milvus.param.collection.CreateCollectionParam;
import io.milvus.param.collection.FieldType;
import io.milvus.param.collection.HasCollectionParam;
import io.milvus.param.collection.LoadCollectionParam;
import io.milvus.param.index.CreateIndexParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 问题簇检测的 Milvus 客户端和手动任务执行器配置。
 */
@Configuration
public class KnowledgeQuestionClusterCheckConfig
{
    /**
     * 创建 Milvus 2.4 Java 客户端。
     *
     * @return 可复用客户端
     */
    @Bean(destroyMethod = "close")
    public MilvusServiceClient milvusServiceClient(
            @Value("${kmp.milvus.host:127.0.0.1}") String host,
            @Value("${kmp.milvus.port:19530}") int port,
            @Value("${kmp.milvus.username:root}") String username,
            @Value("${kmp.milvus.password:milvus}") String password,
            @Value("${kmp.milvus.database-name:default}") String databaseName,
            @Value("${kmp.milvus.collection-name:kmp_question_cluster}") String collectionName,
            @Value("${kmp.milvus.initialize-schema:false}") boolean initializeSchema,
            @Value("${kmp.milvus.embedding-dimension:1024}") int embeddingDimension)
    {
        MilvusServiceClient client = new MilvusServiceClient(ConnectParam.newBuilder()
                .withHost(host).withPort(port).withAuthorization(username, password)
                .withDatabaseName(databaseName).build());
        // 生产默认关闭建表；仅部署初始化阶段显式开启，且只在 Collection 不存在时执行。
        if (initializeSchema)
        {
            initializeCollection(client, collectionName, embeddingDimension);
        }
        return client;
    }

    /**
     * 百炼 REST 客户端统一使用五秒连接、二十秒读取超时。
     *
     * @return 独立 RestClient Builder
     */
    @Bean("qwenRestClientBuilder")
    public RestClient.Builder qwenRestClientBuilder()
    {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(20));
        return RestClient.builder().requestFactory(requestFactory);
    }

    /**
     * 手动检测任务单线程有界执行器。
     *
     * @return 检测任务执行器
     */
    @Bean("questionClusterCheckExecutor")
    public ThreadPoolTaskExecutor questionClusterCheckExecutor()
    {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("question-cluster-check-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }

    /** 创建固定四字段 Collection、IVF_FLAT 索引并加载。 */
    private void initializeCollection(MilvusServiceClient client,
            String collectionName, int embeddingDimension)
    {
        R<Boolean> exists = client.hasCollection(HasCollectionParam.newBuilder()
                .withCollectionName(collectionName).build());
        checkMilvusResponse(exists, "检查问题簇向量集合失败");
        if (Boolean.TRUE.equals(exists.getData()))
        {
            return;
        }
        FieldType clusterId = FieldType.newBuilder().withName("question_cluster_id")
                .withDataType(DataType.Int64).withPrimaryKey(true).withAutoID(false).build();
        FieldType unitId = FieldType.newBuilder().withName("knowledge_unit_id")
                .withDataType(DataType.Int64).build();
        FieldType itemName = FieldType.newBuilder().withName("item_name")
                .withDataType(DataType.VarChar).withMaxLength(200).build();
        FieldType embedding = FieldType.newBuilder().withName("embedding")
                .withDataType(DataType.FloatVector).withDimension(embeddingDimension).build();
        R<?> createResult = client.createCollection(CreateCollectionParam.newBuilder()
                .withCollectionName(collectionName).withEnableDynamicField(false)
                .withFieldTypes(List.of(clusterId, unitId, itemName, embedding)).build());
        checkMilvusResponse(createResult, "创建问题簇向量集合失败");
        R<?> indexResult = client.createIndex(CreateIndexParam.newBuilder()
                .withCollectionName(collectionName).withFieldName("embedding")
                .withIndexName("question_cluster_embedding_idx").withIndexType(IndexType.IVF_FLAT)
                .withMetricType(MetricType.COSINE).withExtraParam("{\"nlist\":1024}")
                .withSyncMode(true).build());
        checkMilvusResponse(indexResult, "创建问题簇向量索引失败");
        R<?> loadResult = client.loadCollection(LoadCollectionParam.newBuilder()
                .withCollectionName(collectionName).withSyncLoad(true).build());
        checkMilvusResponse(loadResult, "加载问题簇向量集合失败");
    }

    /** 校验 Milvus 初始化调用结果。 */
    private void checkMilvusResponse(R<?> response, String message)
    {
        if (response == null || response.getStatus() != R.Status.Success.getCode())
        {
            throw new IllegalStateException(message);
        }
    }
}
