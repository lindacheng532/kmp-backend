package com.atguigu.kmp.service.impl;

import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.atguigu.kmp.dto.KnowledgeQuestionClusterSemanticResult;
import com.atguigu.kmp.service.KnowledgeQuestionClusterSemanticService;
import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 使用 qwen-flash 结构化输出完成边界分数二次判断。
 */
@Slf4j
@Service
public class KnowledgeQuestionClusterSemanticServiceImpl
        implements KnowledgeQuestionClusterSemanticService
{
    private static final String SYSTEM_PROMPT = "你是问题语义匹配器。判断用户问题与候选标准问题是否表达同一诉求。"
            + "只输出符合结构的 JSON：{\"match\":true} 或 {\"match\":false}。";

    @Autowired
    private ChatClient.Builder chatClientBuilder;

    /** {@inheritDoc} */
    @Override
    public boolean shouldMatch(String rewrittenQuestion, KnowledgeQuestionCluster candidate)
    {
        log.info("[问题簇检测][第三层：LLM 语义判断] 开始，候选问题簇ID={}", candidate.getId());
        try
        {
            KnowledgeQuestionClusterSemanticResult result = chatClientBuilder.build().prompt()
                    .system(SYSTEM_PROMPT)
                    .user("用户问题：" + rewrittenQuestion + "\n候选标准问题：" + candidate.getStandardQuestion())
                    .call().entity(KnowledgeQuestionClusterSemanticResult.class);
            if (result == null || result.getMatch() == null)
            {
                throw new ServiceException("二次语义判断返回结果无效");
            }
            log.info("[问题簇检测][第三层：LLM 语义判断] 完成，候选问题簇ID={}，是否关联={}",
                    candidate.getId(), result.getMatch());
            return result.getMatch();
        }
        catch (ServiceException exception)
        {
            throw exception;
        }
        catch (RuntimeException exception)
        {
            throw new ServiceException("二次语义判断调用失败");
        }
    }
}
