package com.forge.modules.system.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 岗位实体
 *
 * @author standadmin
 */
@Data
@TableName("sys_position")
public class SysPosition {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 岗位名称
     */
    private String positionName;

    /**
     * 岗位编码
     */
    private String positionCode;

    /**
     * 部门ID（选填）。ALWAYS 让清空部门时能写入 NULL（updateById 默认跳过 null 字段），
     * 因此调用方必须先查全量实体再 updateById，不可用只带个别字段的实体更新
     */
    @TableField(value = "dept_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long deptId;

    /**
     * 排序
     */
    private Integer sortOrder;

    /**
     * 状态(0:禁用 1:启用)
     */
    private Integer status;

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
