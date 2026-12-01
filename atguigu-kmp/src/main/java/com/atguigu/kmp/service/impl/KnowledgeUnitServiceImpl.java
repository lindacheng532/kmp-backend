package com.atguigu.kmp.service.impl;

import com.atguigu.kmp.config.KmpConfig;
import com.atguigu.kmp.constant.KnowledgeUnitConstants;
import com.atguigu.kmp.dto.DeleteDocumentChunksResponse;
import com.atguigu.kmp.dto.ExternalKnowledgeTaskStatus;
import com.atguigu.kmp.dto.KnowledgeChunk;
import com.atguigu.kmp.dto.KnowledgeChunkPageResponse;
import com.atguigu.kmp.entity.KnowledgeGroup;
import com.atguigu.kmp.entity.KnowledgeImportTask;
import com.atguigu.kmp.entity.KnowledgeUnit;
import com.atguigu.kmp.mapper.KnowledgeUnitMapper;
import com.atguigu.kmp.service.KnowledgeGroupService;
import com.atguigu.kmp.service.KnowledgeUnitService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ISysUserService;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * 知识单元表 服务实现类
 * </p>
 *
 * @author atguigu
 * @since 2026-10-14
 */
@Service
@Slf4j
public class KnowledgeUnitServiceImpl extends ServiceImpl<KnowledgeUnitMapper, KnowledgeUnit> implements KnowledgeUnitService {

    @Autowired
    private KnowledgeGroupService knowledgeGroupService;

    @Autowired
    private KmpConfig kmpConfig;

    @Autowired
    private ISysUserService sysUserService;

    @Autowired
    @Qualifier("knowledgeSystemRestClient")
    private RestClient restClient;

    /** {@inheritDoc} */
    @Override
    public IPage<KnowledgeUnit> pageKnowledgeUnits(Page<KnowledgeUnit> page, KnowledgeUnit query)
    {
        log.info("开始分页查询知识单元，pageNum={}，pageSize={}", page.getCurrent(), page.getSize());
        // 获取知识单元名称, 去除空格, 或将空字符串转为null
        String knowledgeUnitName = StringUtils.trimToNull(query.getKnowledgeUnitName());

        LambdaQueryWrapper<KnowledgeUnit> wrapper = new LambdaQueryWrapper<KnowledgeUnit>()

                // like 和 eq 的第一个参数就是开关，为空时不会拼接对应条件。
                .like(knowledgeUnitName != null, KnowledgeUnit::getKnowledgeUnitName, knowledgeUnitName)
                .eq(query.getKnowledgeGroupId() != null, KnowledgeUnit::getKnowledgeGroupId, query.getKnowledgeGroupId())
                .orderByDesc(KnowledgeUnit::getUpdateTime)
                .orderByDesc(KnowledgeUnit::getId);

        // 执行分页查询
        IPage<KnowledgeUnit> result = this.page(page, wrapper);
        // 补知识组名称
        this.fillKnowledgeGroupNames(result.getRecords());
        // 补充文档下载地址
        this.fillOriginalFileDownloadUrls(result.getRecords());

        return result;
    }

    /** 批量补充当前页知识组名称，避免 N+1 查询。 */
    private void fillKnowledgeGroupNames(List<KnowledgeUnit> knowledgeUnitList)
    {
        // 获取所有知识组 ID
        List<Long> groupIds = knowledgeUnitList.stream()
                .map(KnowledgeUnit::getKnowledgeGroupId)
                .distinct()
                .toList();
        if (groupIds.isEmpty())
        {
            return;
        }

        // 创建知识组 id -> 名称 的映射
        Map<Long, String> groupNameMap = new HashMap<>();

        // 批量查询知识组名称
        List<KnowledgeGroup> knowledgeGroupList = knowledgeGroupService.listByIds(groupIds);

        // 填充知识组 id -> 名称 集合
        for (KnowledgeGroup knowledgeGroup : knowledgeGroupList)
        {
            groupNameMap.put(knowledgeGroup.getId(), knowledgeGroup.getKnowledgeGroupName());
        }

        // 填充知识单元所属的知识组名称
        for (KnowledgeUnit knowledgeUnit : knowledgeUnitList)
        {
            knowledgeUnit.setKnowledgeGroupName(groupNameMap.get(knowledgeUnit.getKnowledgeGroupId()));
        }
    }

    /** 为对外返回的知识单元批量补充 MinIO 完整下载地址。 */
    private void fillOriginalFileDownloadUrls(List<KnowledgeUnit> knowledgeUnitList)
    {
        String endpoint = kmpConfig.getMinioPublicEndpoint();
        for (KnowledgeUnit knowledgeUnit : knowledgeUnitList)
        {
            String downloadUrl = endpoint + knowledgeUnit.getOriginalFileDownloadUrl();
            knowledgeUnit.setOriginalFileDownloadUrl(downloadUrl);
        }
    }


    /** {@inheritDoc} */
    @Override
    public KnowledgeUnit getKnowledgeUnitDetail(Long id)
    {
        log.info("开始查询知识单元详情，knowledgeUnitId={}", id);

        KnowledgeUnit knowledgeUnit = this.getById(id);
        KnowledgeGroup knowledgeGroup = knowledgeGroupService.getById(knowledgeUnit.getKnowledgeGroupId());
        knowledgeUnit.setKnowledgeGroupName(knowledgeGroup == null ? null : knowledgeGroup.getKnowledgeGroupName());
        knowledgeUnit.setCreateUserName(this.findUserDisplayName(knowledgeUnit.getCreateUserId()));
        knowledgeUnit.setUpdateUserName(this.findUserDisplayName(knowledgeUnit.getUpdateUserId()));

        String endpoint = kmpConfig.getMinioPublicEndpoint();
        String downloadUrl = endpoint + knowledgeUnit.getOriginalFileDownloadUrl();
        knowledgeUnit.setOriginalFileDownloadUrl(downloadUrl);

        return knowledgeUnit;
    }


    /** 根据用户 ID 获取详情展示名称。 */
    private String findUserDisplayName(Long userId)
    {
        if (userId == null)
        {
            return null;
        }
        SysUser user = sysUserService.selectUserById(userId);
        return user == null ? null : user.getNickName();
    }


    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveKnowledgeUnitBaseInfo(KnowledgeUnit knowledgeUnit, Long userId)
    {
        Long knowledgeUnitId = knowledgeUnit.getId();
        log.info("开始修改知识单元基础信息，userId={}，knowledgeUnitId={}", userId, knowledgeUnitId);

        // 只构造可编辑字段的更新条件，防止页面篡改文档标识、文件和统计。
        this.lambdaUpdate()
                .eq(KnowledgeUnit::getId, knowledgeUnitId)
                .set(KnowledgeUnit::getKnowledgeUnitName, knowledgeUnit.getKnowledgeUnitName())
                .set(KnowledgeUnit::getKnowledgeGroupId, knowledgeUnit.getKnowledgeGroupId())
                .set(KnowledgeUnit::getUpdateUserId, userId)
                .set(KnowledgeUnit::getUpdateTime, LocalDateTime.now())
                .update();

        return knowledgeUnitId;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeKnowledgeUnit(Long id)
    {
        log.info("开始逻辑删除知识单元，knowledgeUnitId={}", id);

        // 删除知识单元下的全部切片信息

        try {
            // 获取知识单元
            KnowledgeUnit knowledgeUnit = this.getById(id);
            // 获取文档 ID
            String documentId = knowledgeUnit.getDocumentId();

            // 批量清空切片
            DeleteDocumentChunksResponse result = restClient.delete()
                    .uri("/knowledge-units/{documentId}/chunks", documentId)
                    .retrieve()
                    .body(DeleteDocumentChunksResponse.class);
            boolean finalResult = this.removeById(id);
            log.info("逻辑删除知识单元成功，共删除了 {} 个切片", result.getDeletedCount());

            return finalResult;
        } catch (Exception e) {
            log.error("清空切片响应异常", e);
            throw new ServiceException("删除失败");
        }
    }


    /** {@inheritDoc} */
    @Override
    public KnowledgeChunkPageResponse pageChunks(Long id, long pageNum, long pageSize, Long userId)
    {
        KnowledgeUnit knowledgeUnit = this.getById(id);
        String documentId = knowledgeUnit.getDocumentId();
        log.info("开始查询知识单元切片，knowledgeUnitId={}，documentId={}", id, documentId);
        KnowledgeChunkPageResponse result = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/knowledge-units/{documentId}/chunks")
                        .queryParam("page_num", pageNum)
                        .queryParam("page_size", pageSize)
                        .build(documentId))
                .retrieve()
                .body(KnowledgeChunkPageResponse.class);

        // 同步统计数据
        this.updateStatistics(id, result.getChunkCount(), result.getTotalTextLength(), userId);

        return result;
    }

    /** {@inheritDoc} */
    @Override
    public KnowledgeChunk saveChunk(Long id, String chunkId, KnowledgeChunk chunk, Long userId)
    {
        KnowledgeUnit knowledgeUnit = this.getById(id);
        String documentId = knowledgeUnit.getDocumentId();
        log.info("开始保存知识单元切片，knowledgeUnitId={}，documentId={}，chunkId={}", id, documentId, chunkId);

        KnowledgeChunk result;

        if (chunkId == null){

            result = restClient.post()
                    .uri("/knowledge-units/{documentId}/chunks", documentId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(buildChunkRequest(chunk)) // 设置提交的字段
                    .retrieve()
                    .body(KnowledgeChunk.class);
        }else{

            result = restClient.put()
                    .uri("/knowledge-units/{documentId}/chunks/{chunkId}", documentId, chunkId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(buildChunkRequest(chunk)) // 设置提交的字段
                    .retrieve()
                    .body(KnowledgeChunk.class);
        }

        // 同步统计数据
        this.updateStatistics(id, result.getChunkCount(), result.getTotalTextLength(), userId);

        return result;
    }

    /** {@inheritDoc} */
    @Override
    public KnowledgeChunk removeChunk(Long id, String chunkId, Long userId)
    {
        KnowledgeUnit knowledgeUnit = this.getById(id);
        String documentId = knowledgeUnit.getDocumentId();

        log.info("开始删除知识单元切片，userId={}，knowledgeUnitId={}，documentId={}，chunkId={}", userId, id, documentId, chunkId);

        KnowledgeChunk result =  restClient.delete()
                .uri(uriBuilder -> uriBuilder
                        .path("/knowledge-units/{documentId}/chunks/{chunkId}")
                        .build(documentId, chunkId))
                .retrieve()
                .body(KnowledgeChunk.class);

        // 同步统计数据
        this.updateStatistics(id, result.getChunkCount(), result.getTotalTextLength(), userId);

        return result;
    }

    /** 构造外部服务要求的JSON */
    private Map<String, Object> buildChunkRequest(KnowledgeChunk chunk)
    {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("chunk_order", chunk.getChunkOrder());
        request.put("title", chunk.getTitle());
        request.put("parent_title", chunk.getParentTitle());
        request.put("content", chunk.getContent());
        return request;
    }

    /** 刷新本地统计。 */
    private void updateStatistics(Long knowledgeUnitId, Long chunkCount, Long totalTextLength, Long userId)
    {

        LambdaUpdateWrapper<KnowledgeUnit> wrapper = new LambdaUpdateWrapper<KnowledgeUnit>()
                .eq(KnowledgeUnit::getId, knowledgeUnitId)
                .set(KnowledgeUnit::getChunkCount, chunkCount)
                .set(KnowledgeUnit::getTotalTextLength, totalTextLength)
                .set(KnowledgeUnit::getUpdateUserId, userId)
                .set(KnowledgeUnit::getUpdateTime, LocalDateTime.now());

        // 执行更新
        update(wrapper);
    }

    /** {@inheritDoc} */
    @Override
    public KnowledgeUnit findByFileSha256(String fileSha256)
    {
        // 自动将大写/带空格的输入规范化后再校验
        String normalizedSha256 = fileSha256 == null ? null : fileSha256.trim().toLowerCase();
        if (normalizedSha256 == null || !KnowledgeUnitConstants.SHA256_PATTERN.matcher(normalizedSha256).matches())
        {
            throw new ServiceException("文件 SHA-256 格式不正确");
        }
        return this.lambdaQuery()
                .select(KnowledgeUnit::getId, KnowledgeUnit::getKnowledgeUnitName)
                .eq(KnowledgeUnit::getFileSha256, normalizedSha256)
                .last("LIMIT 1")
                .one();
    }


    /** {@inheritDoc} */
    @Override
    public Long createFromCompletedImport(KnowledgeImportTask task, ExternalKnowledgeTaskStatus externalStatus)
    {
        ExternalKnowledgeTaskStatus.Result result = externalStatus.getResult();

        KnowledgeUnit knowledgeUnit = new KnowledgeUnit();
        knowledgeUnit.setDocumentId(result.getDocumentId());
        knowledgeUnit.setKnowledgeGroupId(task.getKnowledgeGroupId());
        knowledgeUnit.setKnowledgeUnitName(result.getItemName());
        knowledgeUnit.setOriginalFileName(task.getFileName());
        knowledgeUnit.setFileSha256(result.getFileSha256());
        knowledgeUnit.setOriginalFileDownloadUrl(result.getOriginalFileDownloadUrl());
        knowledgeUnit.setChunkCount(result.getChunkCount());
        knowledgeUnit.setTotalTextLength(result.getTotalTextLength());
        knowledgeUnit.setCreateUserId(task.getCreateUserId());
        knowledgeUnit.setCreateTime(LocalDateTime.now());
        knowledgeUnit.setIsDeleted(0);

        this.save(knowledgeUnit);
        return knowledgeUnit.getId();
    }


}
