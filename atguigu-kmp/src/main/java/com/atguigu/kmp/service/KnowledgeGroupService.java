package com.atguigu.kmp.service;

import com.atguigu.kmp.entity.KnowledgeGroup;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;

import java.util.List;

/**
 * <p>
 * 知识组表 服务类
 * </p>
 *
 * @author atguigu
 * @since 2026-10-13
 */
public interface KnowledgeGroupService extends IService<KnowledgeGroup> {

    /**
     * 分页查询未删除知识组。
     *
     * @param page MyBatis-Plus 分页参数
     * @param query 查询条件
     * @return 知识组分页数据
     */
    IPage<KnowledgeGroup> pageKnowledgeGroups(Page<KnowledgeGroup> page, KnowledgeGroup query);

    /**
     * 查询知识组详情。
     *
     * @param id 知识组 ID
     * @return 知识组详情
     */
    KnowledgeGroup getKnowledgeGroupDetail(Long id);

    /**
     * 新增或编辑知识组，并维护唯一默认组。
     *
     * @param knowledgeGroup 待保存的知识组
     * @param userId 当前登录用户 ID
     * @return 保存后的知识组 ID
     */
    Long saveKnowledgeGroup(KnowledgeGroup knowledgeGroup, Long userId);

    /**
     * 校验默认组限制后逻辑删除知识组。
     *
     * @param id 知识组 ID
     * @param userId 当前登录用户 ID
     * @return 是否删除成功
     */
    boolean removeKnowledgeGroup(Long id, Long userId);


    /**
     * 查询知识组下拉选项。
     *
     * @return 仅包含 ID、名称和默认标志的知识组
     */
    List<KnowledgeGroup> listKnowledgeGroupOptions();

}
