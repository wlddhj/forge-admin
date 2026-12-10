package com.forge.modules.system.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import org.dromara.core.trans.vo.TransPojo;

import java.time.LocalDateTime;

/**
 * 部门实体
 *
 * @author standadmin
 */
@Data
@TableName("sys_dept")
public class SysDept implements TransPojo {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 租户ID（多租户隔离）
     */
    private Long tenantId;

    /**
     * 部门名称
     */
    private String deptName;

    /**
     * 父部门ID
     */
    private Long parentId;

    /**
     * 祖级列表
     */
    private String ancestors;

    /**
     * 历史负责人文本。关联账号后保留登录名供旧接口读取。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String leader;

    /** 当前负责人账号 ID，未关联用户时为 null。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long leaderUserId;

    /**
     * 邮箱
     */
    private String email;

    /**
     * 电话
     */
    private String phone;

    /**
     * 状态(0:禁用 1:启用)
     */
    private Integer status;

    /**
     * 排序
     */
    private Integer sortOrder;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /**
     * 删除标记
     */
    @TableLogic
    private Integer deleted;
}
