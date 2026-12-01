package com.atguigu.kmp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * 问题簇检测单题明细表
 * </p>
 *
 * @author atguigu
 * @since 2026-10-14
 */
@Data
@TableName("kmp_knowledge_question_cluster_check_task_detail")
public class KnowledgeQuestionClusterCheckTaskDetail implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 检测明细主键ID
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * 检测任务ID
     */
    private Long taskId;

    /**
     * 查询日志主键ID的字符串形式
     */
    private String questionId;

    /**
     * 用户问题时间
     */
    private LocalDateTime questionTime;

    /**
     * 单个有效知识单元名称，多名称跳过时为空
     */
    private String itemName;

    /**
     * 改写后问题快照
     */
    private String rewrittenQuestion;

    /**
     * 明细状态：0-待处理，1-处理中，2-成功，3-失败，4-跳过
     */
    private Integer detailStatus;

    /**
     * 匹配动作：0-未决，1-关联已有，2-新建问题簇
     */
    private Integer matchAction;

    /**
     * 成功关联或创建的问题簇ID
     */
    private Long questionClusterId;

    /**
     * 最终失败原因或业务跳过原因
     */
    private String failureReason;

    /**
     * 处理完成时间
     */
    private LocalDateTime processTime;

    /**
     * 创建人用户ID
     */
    private Long createUserId;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 最后修改人用户ID
     */
    private Long updateUserId;

    /**
     * 最后修改时间
     */
    private LocalDateTime updateTime;

    /**
     * 逻辑删除：0-未删除，1-已删除
     */
    @TableLogic
    private Integer isDeleted;
}
