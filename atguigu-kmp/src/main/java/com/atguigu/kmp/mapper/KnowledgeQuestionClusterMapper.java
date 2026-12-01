package com.atguigu.kmp.mapper;

import com.atguigu.kmp.entity.KnowledgeQuestionCluster;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 问题簇 Mapper；单表操作由 MyBatis-Plus 提供。
 */
public interface KnowledgeQuestionClusterMapper extends BaseMapper<KnowledgeQuestionCluster>
{
    /**
     * 关联知识单元和知识组分页查询问题簇。
     *
     * @param page 分页参数
     * @param query 查询条件
     * @return 问题簇分页
     */
    IPage<KnowledgeQuestionCluster> selectQuestionClusterPage(
            Page<KnowledgeQuestionCluster> page,
            @Param("query") KnowledgeQuestionCluster query);

    /** 分页查询知识缺失计数大于零的问题簇。 */
    IPage<KnowledgeQuestionCluster> selectKnowledgeMissingPage(
            Page<KnowledgeQuestionCluster> page,
            @Param("query") KnowledgeQuestionCluster query);

    /** 按知识单元名称查询热门已发布 FAQ。 */
    List<KnowledgeQuestionCluster> selectRecommendedFaqs(
            @Param("itemName") String itemName,
            @Param("limit") int limit);

    /** 回查 ES 候选中仍然有效的已发布 FAQ。 */
    List<KnowledgeQuestionCluster> selectPublishedFaqsByIds(@Param("ids") List<Long> ids);

    /** 查询点选时仍然有效的已发布 FAQ 答案。 */
    KnowledgeQuestionCluster selectPublishedFaqById(@Param("id") Long id);

}