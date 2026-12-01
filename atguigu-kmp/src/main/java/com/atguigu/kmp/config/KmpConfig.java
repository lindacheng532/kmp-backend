package com.atguigu.kmp.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import lombok.Data;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Data
@Configuration
@MapperScan("com.atguigu.kmp.mapper")

//这是一个"全局开关"，它启用的是整个应用上下文的定时任务能力
@EnableScheduling
public class KmpConfig
{

    /** MinIO 公网访问端点，不包对象路径。 */
    @Value("${kmp.minio-public-endpoint}")
    private String minioPublicEndpoint;

    @Value("${kmp.knowledge-import.poll-interval-ms:5000}")
    private long knowledgeImportPollIntervalMs;

    @Value("${kmp.knowledge-import.batch-size:100}")
    private int knowledgeImportBatchSize;

    @Value("${kmp.knowledge-import.pending-expire-minutes:30}")
    private long knowledgeImportPendingExpireMinutes;


    @Value("${kmp.knowledge-system.base-url}")
    private String knowledgeSystemBaseUrl;

    @Value("${kmp.knowledge-system.connect-timeout}")
    private Duration knowledgeSystemConnectTimeout;

    @Value("${kmp.knowledge-system.read-timeout}")
    private Duration knowledgeSystemReadTimeout;

    //////////////////

    /** 外部问题簇服务基础地址。 */
    @Value("${kmp.question-cluster.external-base-url:}")
    private String questionClusterExternalBaseUrl;

    /** 外部问题簇服务 HTTP 连接超时。 */
    @Value("${kmp.question-cluster.connect-timeout:3s}")
    private Duration questionClusterConnectTimeout;

    /** 外部问题簇服务 HTTP 读取超时。 */
    @Value("${kmp.question-cluster.read-timeout:30s}")
    private Duration questionClusterReadTimeout;

    ////////////////////

    /** FAQ Elasticsearch 基础地址。 */
    @Value("${kmp.faq-search.base-url:}")
    private String faqSearchBaseUrl;

    /** FAQ Elasticsearch 索引名称。 */
    @Value("${kmp.faq-search.index-name:}")
    private String faqSearchIndexName;

    /** FAQ Elasticsearch HTTP 连接超时。 */
    @Value("${kmp.faq-search.connect-timeout:3s}")
    private Duration faqSearchConnectTimeout;

    /** FAQ Elasticsearch HTTP 读取超时。 */
    @Value("${kmp.faq-search.read-timeout:10s}")
    private Duration faqSearchReadTimeout;

    ////////////////////

    /** 直接查询日志 Stream。 */
    @Value("${kmp.dashboard.query-log-stream-key:kmp:knowledge-query-log:stream}")
    private String dashboardQueryLogStreamKey;

    /** FAQ 访问日志 Stream。 */
    @Value("${kmp.dashboard.faq-log-stream-key:kmp:faq-visit-log:stream}")
    private String dashboardFaqLogStreamKey;

    /** 两类日志共享的消费组。 */
    @Value("${kmp.dashboard.consumer-group:kmp-dashboard-writer}")
    private String dashboardConsumerGroup;

    /** Stream 单批最大读取数量。 */
    @Value("${kmp.dashboard.stream.batch-size:100}")
    private int dashboardStreamBatchSize;

    /** Stream 阻塞读取时间。 */
    @Value("${kmp.dashboard.stream.block-timeout:2s}")
    private Duration dashboardStreamBlockTimeout;

    /** Pending 消息允许的最大空闲时间。 */
    @Value("${kmp.dashboard.stream.pending-idle:60s}")
    private Duration dashboardStreamPendingIdle;

    /** 消息进入死信 Stream 前的最大处理次数。 */
    @Value("${kmp.dashboard.stream.max-retries:5}")
    private int dashboardStreamMaxRetries;

    /** Stream 近似裁剪长度。 */
    @Value("${kmp.dashboard.stream.max-length:100000}")
    private long dashboardStreamMaxLength;

    /** 单个请求处理锁超时。 */
    @Value("${kmp.dashboard.idempotent-lock-timeout:30s}")
    private Duration dashboardIdempotentLockTimeout;

    /** 当前应用名称，用于组成 Stream 消费者名称。 */
    @Value("${spring.application.name:ruoyi-admin}")
    private String applicationName;



    /**
     * RestClient客户端：调用知识库接口
     *
     * @return RestClient
     */
    @Bean("knowledgeSystemRestClient")
    public RestClient knowledgeSystemRestClient()
    {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        // 设置连接超时时间：默认值是-1 永不超时
        requestFactory.setConnectTimeout(knowledgeSystemConnectTimeout);
        // 设置读取超时时间：默认值是-1 永不超时
        requestFactory.setReadTimeout(knowledgeSystemReadTimeout);

        return RestClient
                .builder()
                .requestFactory(requestFactory)
                .baseUrl(knowledgeSystemBaseUrl)
                .build();
    }


    /**
     * 创建外部问题簇客户端。
     *
     * @return 外部问题簇 RestClient
     */
    @Bean("questionClusterRestClient")
    public RestClient questionClusterRestClient()
    {
        return buildOptionalBaseUrlRestClient(questionClusterExternalBaseUrl,
                questionClusterConnectTimeout, questionClusterReadTimeout);
    }

    /**
     * 创建 FAQ Elasticsearch 客户端。
     *
     * @return FAQ 搜索 RestClient
     */
    @Bean("faqSearchRestClient")
    public RestClient faqSearchRestClient()
    {
        return buildOptionalBaseUrlRestClient(faqSearchBaseUrl,
                faqSearchConnectTimeout, faqSearchReadTimeout);
    }

    /**
     * 注册 MySQL 分页插件；分页插件应保持为内部插件链的最后一项。
     *
     * @return MyBatis-Plus 插件链
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor()
    {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }


    /** 按可选基础地址和独立超时创建 RestClient。 */
    private RestClient buildOptionalBaseUrlRestClient(String baseUrl,
                                                      Duration connectTimeout, Duration readTimeout)
    {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        RestClient.Builder builder = RestClient.builder().requestFactory(requestFactory);
        // 地址留空时保留 Bean，由调用端在请求前给出明确的配置错误。
        if (baseUrl != null && !baseUrl.isBlank())
        {
            builder.baseUrl(baseUrl.trim());
        }
        return builder.build();
    }
}