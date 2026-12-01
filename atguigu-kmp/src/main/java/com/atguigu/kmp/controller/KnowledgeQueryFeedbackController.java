package com.atguigu.kmp.controller;

import com.atguigu.kmp.dto.KnowledgeQueryFeedbackModels.KnowledgeQueryFeedbackRequest;
import com.atguigu.kmp.dto.KnowledgeQueryFeedbackModels.KnowledgeQueryFeedbackResult;
import com.atguigu.kmp.service.KnowledgeQueryLogService;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 登录用户的直接知识查询反馈接口。
 */
@Validated
@RestController
@RequestMapping("/kmp/knowledgeQuery/log")
public class KnowledgeQueryFeedbackController extends BaseController
{
    @Autowired
    private KnowledgeQueryLogService knowledgeQueryLogService;

    /**
     * 更新当前用户正常回答的反馈状态。
     *
     * @param requestId 查询请求 ID
     * @param request 反馈内容
     * @return 最终保存状态
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @PutMapping("/{requestId}/feedback")
    public AjaxResult updateFeedback(
            @PathVariable @NotBlank(message = "请求 ID 不能为空")
            @Size(max = 128, message = "请求 ID 不能超过128个字符") String requestId,
            @Validated @RequestBody KnowledgeQueryFeedbackRequest request)
    {
        KnowledgeQueryFeedbackResult result = knowledgeQueryLogService.updateFeedback(
                requestId, getUserId(), request.getFeedbackStatus());
        return AjaxResult.success("反馈成功", result);
    }
}
