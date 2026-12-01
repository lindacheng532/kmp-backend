# KMP Backend

基于 **Spring Boot 3、RuoYi 和 Spring AI** 构建的智能知识库后台服务。项目提供知识内容管理、FAQ 检索、向量检索、结果重排、问题聚类、查询日志与反馈等能力。

> 项目采用 Maven 多模块结构，AI 知识库业务主要位于 `atguigu-kmp` 模块，后台基础管理能力复用 RuoYi。

## 功能概览

- **知识管理**：知识分组、知识单元管理。
- **知识导入**：导入任务管理，并可对接外部知识处理服务。
- **FAQ 检索**：基于 Elasticsearch 的 FAQ 检索。
- **向量检索**：通过 Embedding 模型生成向量，使用 Milvus 存储和检索。
- **结果重排**：使用 Reranker 模型对候选结果进行相关性重排。
- **问题聚类**：问题聚类管理及聚类检查任务。
- **查询运营**：查询日志、会话、用户反馈及 FAQ 日志管理。
- **异步处理**：使用 Redis Stream 处理相关消息。
- **系统管理**：复用 RuoYi 的用户、角色、菜单和权限等基础能力。

## 技术栈

| 类别 | 技术 |
| --- | --- |
| 语言 | Java 17 |
| 基础框架 | Spring Boot 3.5.x、RuoYi |
| AI 集成 | Spring AI 1.1.x、DashScope / Qwen |
| 数据访问 | MyBatis-Plus 3.5.x |
| 关系型数据库 | MySQL |
| 向量数据库 | Milvus |
| 搜索引擎 | Elasticsearch |
| 缓存与消息 | Redis、Redis Stream |
| 对象存储 | MinIO |
| 构建工具 | Maven |

## 系统架构

```mermaid
flowchart TD
    A[管理后台 / API 调用方] --> B[Spring Boot 应用]
    B --> C[RuoYi 基础管理模块]
    B --> D[atguigu-kmp 知识库业务模块]
    D --> E[(MySQL)]
    D --> F[(Redis / Redis Stream)]
    D --> G[(Elasticsearch FAQ 索引)]
    D --> H[(Milvus 向量库)]
    D --> I[DashScope / Qwen Embedding]
    D --> J[DashScope / Qwen Reranker]
    D --> K[MinIO 对象存储]
    D --> L[外部知识处理服务]
```

## 项目结构

| 模块 | 说明 |
| --- | --- |
| `ruoyi-admin` | 应用启动入口及后台接口 |
| `ruoyi-framework` | 框架核心配置 |
| `ruoyi-system` | 系统管理业务 |
| `ruoyi-quartz` | 定时任务 |
| `ruoyi-generator` | 代码生成 |
| `ruoyi-common` | 通用工具与公共组件 |
| `atguigu-kmp` | 智能知识库业务模块 |

## 环境要求

- JDK 17
- Maven
- MySQL
- Redis
- Elasticsearch
- Milvus
- MinIO
- DashScope API Key（使用 Qwen 模型时）
- 外部知识处理服务（启用对应导入流程时）

## 本地运行

### 1. 克隆项目

```bash
git clone https://github.com/lindacheng532/kmp-backend.git
cd kmp-backend
```

### 2. 准备基础设施

启动 MySQL、Redis、Elasticsearch、Milvus 和 MinIO，并按项目实际提供的 SQL 脚本初始化数据库。

### 3. 修改配置

根据运行环境修改 `ruoyi-admin/src/main/resources/application.yml` 及相关 profile 配置，重点检查：

- MySQL、Redis 连接信息
- DashScope API 地址和 API Key
- Milvus 地址及 Collection 配置
- Elasticsearch 地址及索引配置
- MinIO endpoint、账号和密码
- 外部知识处理服务地址

请勿将真实密码、API Key 或生产环境密钥提交到 Git 仓库。

### 4. 编译打包

在项目根目录执行：

```bash
mvn clean package -DskipTests
```

### 5. 启动应用

可通过 IDE 运行 RuoYi Admin 模块的启动类，或运行 Maven 构建生成的应用 JAR：

```bash
java -jar ruoyi-admin/target/ruoyi-admin.jar
```

实际 JAR 文件名以构建产物为准。

## 核心配置参考

以下为项目配置中使用的默认连接信息或模型参数，部署时请按实际环境调整。

| 配置项 | 默认值 / 说明 |
| --- | --- |
| 应用端口 | `8080` |
| Redis | `localhost:6379` |
| Embedding 模型 | `text-embedding-v4` |
| Embedding 向量维度 | `1024` |
| Reranker 模型 | `qwen3-rerank` |
| Milvus | `localhost:19530` |
| Milvus Collection | `kmp_question_cluster` |
| Milvus 索引 / 距离 | `IVF_FLAT` / `COSINE` |
| Elasticsearch | `localhost:9200` |
| FAQ 索引 | `kmp_faq_question` |
| MinIO | `localhost:9000` |
| 外部知识处理服务 | `localhost:8000` |

模型服务通过 OpenAI-compatible 方式配置 DashScope。请以项目配置文件中的实际参数为准。

## API 文档

项目集成 Springdoc OpenAPI。应用启动后可访问：

- Swagger UI：[`http://localhost:8080/swagger-ui.html`](http://localhost:8080/swagger-ui.html)
- OpenAPI JSON：[`http://localhost:8080/v3/api-docs`](http://localhost:8080/v3/api-docs)

如果配置了统一上下文路径或网关，请补充相应前缀。

## 主要知识库 API 控制器

| Controller | 主要职责 |
| --- | --- |
| `KnowledgeGroupController` | 知识分组管理 |
| `KnowledgeUnitController` | 知识单元管理 |
| `KnowledgeImportTaskController` | 知识导入任务管理 |
| `KnowledgeFaqLogController` | FAQ 相关日志 |
| `KnowledgeQueryLogController` | 查询日志 |
| `KnowledgeQuerySessionController` | 查询会话 |
| `KnowledgeQueryFeedbackController` | 查询反馈 |
| `KnowledgeQuestionClusterController` | 问题聚类管理 |
| `KnowledgeQuestionClusterCheckTaskController` | 问题聚类检查任务 |

具体请求路径、参数和响应结构以代码注解及运行时 OpenAPI 文档为准。

## AI 能力说明

### Embedding

`KnowledgeQwenEmbeddingClient` 调用 DashScope Embedding 服务，当前配置模型为 `text-embedding-v4`，向量维度为 1024。生成的向量用于语义检索场景。

### Reranker

`KnowledgeQwenRerankerClient` 调用 `qwen3-rerank` 对初步召回的候选内容进行相关性重排。当前实现限制候选数量最多为 20 条，并对模型返回的索引和分数进行校验。

### 数据存储与检索

- MySQL：业务数据及系统管理数据。
- Elasticsearch：FAQ 搜索索引。
- Milvus：向量数据存储与相似度检索。
- Redis：缓存及 Redis Stream 消息处理。
- MinIO：对象存储。

## 部署建议

1. 为开发、测试和生产环境使用独立配置。
2. 通过环境变量或密钥管理服务注入密码和模型 API Key。
3. 为 MySQL、Redis、Elasticsearch、Milvus 和 MinIO 配置持久化及备份。
4. 为模型调用配置超时、重试、限流和日志记录。
5. 生产环境启用 HTTPS 和细粒度权限控制，并限制调试接口访问范围。

## License

请以仓库中实际的 LICENSE 文件及项目权利人声明为准。
