package com.atguigu.kmp.controller;

import com.atguigu.kmp.dto.KnowledgeFaqModels;
import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.atguigu.kmp.service.KnowledgeQuestionClusterService;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.PageDomain;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.core.page.TableSupport;
import com.ruoyi.common.enums.BusinessType;
import jakarta.validation.constraints.Positive;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;


/**
 * 问题管理接口，提供手工问题簇维护、向量同步和 FAQ 发布能力。
 */
@Slf4j
@RestController
@RequestMapping("/kmp/questionCluster")
public class KnowledgeQuestionClusterController extends BaseController
{
    @Autowired
    private KnowledgeQuestionClusterService knowledgeQuestionClusterService;

    /**
     * GET /kmp/questionCluster/faq/recommendations：查询当前知识单元的热门 FAQ。
     *
     * @param itemName 外部知识库识别的知识单元名称
     * @return 不包含答案的 FAQ 列表
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @GetMapping("/faq/recommendations")
    public AjaxResult recommendFaqs(@RequestParam(required = false) String itemName)
    {
        Long userId = getUserId();
        log.debug("开始处理热门 FAQ 请求，userId={}，hasItemName={}",
                userId, itemName != null && !itemName.trim().isEmpty());
        List<KnowledgeFaqModels.KnowledgeFaqItem> faqItems = knowledgeQuestionClusterService.listRecommendedFaqs(itemName);
        log.debug("完成处理热门 FAQ 请求，userId={}，resultCount={}", userId, faqItems.size());
        return AjaxResult.success(faqItems);
    }

    /**
     * GET /kmp/questionCluster/faq/suggestions：查询 FAQ 输入联想。
     *
     * @param keyword 用户当前输入内容
     * @return 不包含答案的 FAQ 列表
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @GetMapping("/faq/suggestions")
    public AjaxResult suggestFaqs(@RequestParam(required = false) String keyword)
    {
        Long userId = getUserId();
        int keywordLength = keyword == null ? 0 : keyword.trim().length();
        log.debug("开始处理 FAQ 联想请求，userId={}，keywordLength={}", userId, keywordLength);
        List<KnowledgeFaqModels.KnowledgeFaqItem> faqItems = knowledgeQuestionClusterService.listSuggestedFaqs(keyword);
        log.debug("完成处理 FAQ 联想请求，userId={}，keywordLength={}，resultCount={}",
                userId, keywordLength, faqItems.size());
        return AjaxResult.success(faqItems);
    }

    /**
     * POST /kmp/questionCluster/faq/{id}/answer：点选 FAQ 后查询有权答案并记录访问。
     *
     * @param id 问题簇 ID
     * @param request 携带可重放的请求 ID
     * @return 权限校验通过后的 FAQ 答案
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @PostMapping("/faq/{id}/answer")
    public AjaxResult getFaqAnswer(@PathVariable @Positive(message = "FAQ ID 不正确") Long id,
                                   @Validated @RequestBody KnowledgeFaqModels.KnowledgeFaqAnswerRequest request)
    {
        KnowledgeFaqModels.KnowledgeFaqAnswer answer = knowledgeQuestionClusterService
                .getFaqAnswer(id, getUserId(), request.getRequestId().trim());
        return AjaxResult.success(answer);
    }

    /**
     * GET /kmp/questionCluster/list：分页查询问题簇。
     *
     * @param query 查询条件
     * @return 若依分页响应
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:list')")
    @GetMapping("/list")
    public TableDataInfo list(KnowledgeQuestionCluster query)
    {
        PageDomain pageDomain = TableSupport.buildPageRequest();
        IPage<KnowledgeQuestionCluster> result = knowledgeQuestionClusterService.pageQuestionClusters(
                new Page<>(pageDomain.getPageNum(), pageDomain.getPageSize()), query);
        TableDataInfo response = new TableDataInfo(result.getRecords(), result.getTotal());
        response.setCode(HttpStatus.SUCCESS);
        response.setMsg("查询成功");
        return response;
    }

    /**
     * GET /kmp/questionCluster/missing/list：分页查询知识缺失问题簇。
     *
     * @param query 查询条件
     * @return 按缺失合计降序的若依分页响应
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeMissing:list')")
    @GetMapping("/missing/list")
    public TableDataInfo missingList(KnowledgeQuestionCluster query)
    {
        PageDomain pageDomain = TableSupport.buildPageRequest();
        IPage<KnowledgeQuestionCluster> result = knowledgeQuestionClusterService.pageKnowledgeMissing(
                new Page<>(pageDomain.getPageNum(), pageDomain.getPageSize()), query);
        TableDataInfo response = new TableDataInfo(result.getRecords(), result.getTotal());
        response.setCode(HttpStatus.SUCCESS);
        response.setMsg("查询成功");
        return response;
    }

    /**
     * GET /kmp/questionCluster/{id}：查询问题簇详情。
     *
     * @param id 问题簇 ID
     * @return 问题簇详情
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:query')")
    @GetMapping("/{id}")
    public AjaxResult getInfo(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id)
    {
        return AjaxResult.success(knowledgeQuestionClusterService.getQuestionClusterDetail(id));
    }

    /**
     * POST /kmp/questionCluster：手工新增问题簇。
     *
     * @param cluster 可编辑字段
     * @return 问题簇 ID 和向量同步结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:add')")
    @Log(title = "问题簇", businessType = BusinessType.INSERT)
    @PostMapping
    public AjaxResult add(@Validated @RequestBody KnowledgeQuestionCluster cluster)
    {
        Map<String, Object> result = knowledgeQuestionClusterService
                .createQuestionCluster(cluster, getUserId());
        boolean vectorSynced = Boolean.TRUE.equals(result.get("vectorSynced"));
        return AjaxResult.success(vectorSynced
                ? "新增问题簇成功" : "问题簇已保存，向量同步失败，请重试", result);
    }

    /**
     * PUT /kmp/questionCluster：编辑问题簇白名单字段。
     *
     * @param cluster 可编辑字段及 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:edit')")
    @Log(title = "问题簇", businessType = BusinessType.UPDATE)
    @PutMapping
    public AjaxResult edit(@Validated @RequestBody KnowledgeQuestionCluster cluster)
    {
        knowledgeQuestionClusterService.updateQuestionCluster(cluster, getUserId());
        return AjaxResult.success();
    }

    /**
     * DELETE /kmp/questionCluster/{id}：删除未发布问题簇。
     *
     * @param id 问题簇 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:remove')")
    @Log(title = "问题簇", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public AjaxResult remove(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id)
    {
        knowledgeQuestionClusterService.removeQuestionCluster(id, getUserId());
        return AjaxResult.success();
    }

    /**
     * POST /kmp/questionCluster/{id}/vector/retry：重试同步问题向量。
     *
     * @param id 问题簇 ID
     * @return 同步结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:edit')")
    @PostMapping("/{id}/vector/retry")
    public AjaxResult retryVector(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id)
    {
        return AjaxResult.success("向量同步成功",
                knowledgeQuestionClusterService.retryVectorSync(id, getUserId()));
    }

    /**
     * POST /kmp/questionCluster/{id}/reference-answer：生成但不保存参考答案。
     *
     * @param id 问题簇 ID
     * @return 参考答案
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:generate')")
    @PostMapping("/{id}/reference-answer")
    public AjaxResult generateAnswer(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id)
    {
        Map<String, Object> result = Map.of("referenceAnswer",
                knowledgeQuestionClusterService.generateReferenceAnswer(id));
        return AjaxResult.success("生成参考答案成功", result);
    }

    /**
     * POST /kmp/questionCluster/{id}/publish：发布沉淀中或待发布问题簇。
     *
     * @param id 问题簇 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:publish')")
    @Log(title = "问题簇发布", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/publish")
    public AjaxResult publish(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id)
    {
        knowledgeQuestionClusterService.publishQuestionCluster(id, getUserId());
        return AjaxResult.success();
    }

    /**
     * POST /kmp/questionCluster/{id}/unpublish：取消发布问题簇。
     *
     * @param id 问题簇 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:unpublish')")
    @Log(title = "问题簇取消发布", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/unpublish")
    public AjaxResult unpublish(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id)
    {
        knowledgeQuestionClusterService.unpublishQuestionCluster(id, getUserId());
        return AjaxResult.success();
    }
}