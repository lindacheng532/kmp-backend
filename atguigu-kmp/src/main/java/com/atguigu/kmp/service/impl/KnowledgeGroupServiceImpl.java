package com.atguigu.kmp.service.impl;

import com.atguigu.kmp.entity.KnowledgeGroup;
import com.atguigu.kmp.mapper.KnowledgeGroupMapper;
import com.atguigu.kmp.service.KnowledgeGroupService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ISysUserService;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 知识组表 服务实现类
 * </p>
 *
 * @author atguigu
 * @since 2026-10-13
 */

@Service
@Slf4j // 日志
public class KnowledgeGroupServiceImpl extends ServiceImpl<KnowledgeGroupMapper, KnowledgeGroup> implements KnowledgeGroupService {


    @Autowired
    private ISysUserService sysUserService;

    /** {@inheritDoc} */
    @Override
    public IPage<KnowledgeGroup> pageKnowledgeGroups(Page<KnowledgeGroup> page, KnowledgeGroup query)
    {
        log.info("分页查询知识组列表");
        // 获取知识组名称, 去除空格, 或将空字符串转为null
        String normalizedName = StringUtils.trimToNull(query.getKnowledgeGroupName());

        // 构建查询条件
        LambdaQueryWrapper<KnowledgeGroup> wrapper = new LambdaQueryWrapper<KnowledgeGroup>()

                // like 的第一个参数就是开关，为空时不会拼接对应条件。
                .like(normalizedName != null, KnowledgeGroup::getKnowledgeGroupName, normalizedName)

                // 按照更新时间降序排序, 按照ID降序排序
                .orderByDesc(KnowledgeGroup::getUpdateTime)
                .orderByDesc(KnowledgeGroup::getId);

        // 执行查询并返回结果
        return this.page(page, wrapper);
    }

    /** {@inheritDoc} */
    @Override
    public KnowledgeGroup getKnowledgeGroupDetail(Long id)
    {
        log.info("获取知识组详情，id={}", id);
        KnowledgeGroup knowledgeGroup = this.getById(id);
        if (knowledgeGroup == null)
        {
            throw new ServiceException("知识组不存在或已删除");
        }
        knowledgeGroup.setCreateUserName(this.findUserDisplayName(knowledgeGroup.getCreateUserId()));
        knowledgeGroup.setUpdateUserName(this.findUserDisplayName(knowledgeGroup.getUpdateUserId()));
        return knowledgeGroup;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveKnowledgeGroup(KnowledgeGroup knowledgeGroup, Long userId)
    {

        boolean editing = knowledgeGroup.getId() != null;
        log.info("开始{}知识组", editing ? "编辑" : "新增");

        LocalDateTime now = LocalDateTime.now();
        if (!editing)
        {
            // 新增接口必须忽略客户端伪造的主键和全部只允许后端赋值的字段。
            knowledgeGroup.setId(null);
            knowledgeGroup.setCreateUserId(userId);
            knowledgeGroup.setCreateTime(now);
            knowledgeGroup.setUpdateUserId(null);
            knowledgeGroup.setUpdateTime(null);
            knowledgeGroup.setIsDeleted(0);
        }

        else
        {
            if (this.getById(knowledgeGroup.getId()) == null)
            {
                throw new ServiceException("知识组不存在或已删除");
            }

            knowledgeGroup.setCreateUserId(null);
            knowledgeGroup.setCreateTime(null);
            knowledgeGroup.setUpdateUserId(userId);
            knowledgeGroup.setUpdateTime(now);
            knowledgeGroup.setIsDeleted(null);
        }

        // 如果当前知识组被设置为默认知识组，则将其他知识组的默认设置取消
        if (Integer.valueOf(1).equals(knowledgeGroup.getIsDefault()))
        {
            Long currentId = knowledgeGroup.getId();
            this.lambdaUpdate()
                    .eq(KnowledgeGroup::getIsDefault, 1)
                    .ne(currentId != null, KnowledgeGroup::getId, currentId)
                    .set(KnowledgeGroup::getIsDefault, 0)
                    .set(KnowledgeGroup::getUpdateUserId, userId)
                    .set(KnowledgeGroup::getUpdateTime, now)
                    .update();
        }

        this.saveOrUpdate(knowledgeGroup);
        return knowledgeGroup.getId();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeKnowledgeGroup(Long id, Long userId)
    {
        log.info("删除知识组，userId={}，knowledgeGroupId={}", userId, id);

        KnowledgeGroup knowledgeGroup = this.getById(id);
        if (knowledgeGroup == null)
        {
            throw new ServiceException("知识组不存在或已删除");
        }

        if (Integer.valueOf(1).equals(knowledgeGroup.getIsDefault()))
        {
            log.warn("知识组删除被阻止，userId={}，knowledgeGroupId={}，reason=default", userId, id);
            throw new ServiceException("默认知识组不能删除，请先取消默认设置");
        }

        return this.removeById(id);
    }


    /** {@inheritDoc} */
    @Override
    public List<KnowledgeGroup> listKnowledgeGroupOptions()
    {
        List<KnowledgeGroup> groupOptions = this.lambdaQuery()
                // 这里只查三列，够选择知识组即可。
                .select(
                        KnowledgeGroup::getId,
                        KnowledgeGroup::getKnowledgeGroupName,
                        KnowledgeGroup::getIsDefault
                )
                // 先按 `isDefault` 倒序，默认组自然排到最前面
                .orderByDesc(KnowledgeGroup::getIsDefault)
                // 名称相同时再用 ID 保证顺序稳定。
                .orderByAsc(KnowledgeGroup::getKnowledgeGroupName)
                .orderByAsc(KnowledgeGroup::getId)
                .list();
        return groupOptions;
    }


    /** 根据用户 ID 获取用于展示的昵称。 */
    private String findUserDisplayName(Long userId)
    {
        if (userId == null)
        {
            return null;
        }
        SysUser user = sysUserService.selectUserById(userId);
        return user.getNickName();
    }


}
