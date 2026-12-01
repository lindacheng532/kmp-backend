package com.atguigu.kmp.service;

import com.atguigu.kmp.dto.ExternalKnowledgeTaskStatus;
import com.atguigu.kmp.dto.KnowledgeChunk;
import com.atguigu.kmp.dto.KnowledgeChunkPageResponse;
import com.atguigu.kmp.entity.KnowledgeImportTask;
import com.atguigu.kmp.entity.KnowledgeUnit;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;

/**
 * <p>
 * 知识单元表 服务类
 * </p>
 *
 * @author atguigu
 * @since 2026-10-14
 */
public interface KnowledgeUnitService extends IService<KnowledgeUnit> {

    /**
     * 按名称和知识组分页查询知识单元。
     *
     * @param page 分页参数
     * @param query 查询条件
     * @return 知识单元分页
     */
    IPage<KnowledgeUnit> pageKnowledgeUnits(Page<KnowledgeUnit> page, KnowledgeUnit query);

    /**
     * 查询不加载切片正文的基础详情。
     *
     * @param id 知识单元 ID
     * @return 基础详情
     */
    KnowledgeUnit getKnowledgeUnitDetail(Long id);

    /**
     * 只修改知识单元名称和所属组。
     *
     * @param knowledgeUnit 编辑对象
     * @param userId 当前用户 ID
     * @return 知识单元 ID
     */
    Long saveKnowledgeUnitBaseInfo(KnowledgeUnit knowledgeUnit, Long userId);


    /**
     * 分页查询外部切片并修复本地统计快照。
     *
     * @param id 知识单元 ID
     * @param pageNum 页码
     * @param pageSize 每页数量
     * @param userId 当前用户 ID
     * @return 切片分页数据
     */
    KnowledgeChunkPageResponse pageChunks(Long id, long pageNum, long pageSize, Long userId);

    /**
     * 新增或完整替换单个外部切片的顺序和内容。
     *
     * @param id 知识单元 ID
     * @param chunkId 切片 ID，新增时为 null
     * @param chunk 切片请求
     * @param userId 当前用户 ID
     * @return 外部服务权威结果
     */
    KnowledgeChunk saveChunk(Long id, String chunkId, KnowledgeChunk chunk, Long userId);

    /**
     * 删除单个外部切片。
     *
     * @param id 知识单元 ID
     * @param chunkId 切片 ID
     * @param userId 当前用户 ID
     * @return 删除后权威统计
     */
    KnowledgeChunk removeChunk(Long id, String chunkId, Long userId);

    /**
     * 物理删除外部文档切片后逻辑删除平台元数据。
     *
     * @param id 知识单元 ID
     * @return 是否删除成功
     */
    boolean removeKnowledgeUnit(Long id);

    /**
     * 查询文件摘要对应的已有知识单元。
     *
     * @param fileSha256 文件摘要
     * @return 只含 ID 和名称的知识单元，不重复时为 null
     */
    KnowledgeUnit findByFileSha256(String fileSha256);

    /**
     * 创建知识单元。
     *
     * @param task 轮询时的导入任务
     * @param externalStatus 外部完成态
     * @return 知识单元 ID；校验失败并将任务转失败时为 null
     */
    Long createFromCompletedImport(KnowledgeImportTask task, ExternalKnowledgeTaskStatus externalStatus);
}
