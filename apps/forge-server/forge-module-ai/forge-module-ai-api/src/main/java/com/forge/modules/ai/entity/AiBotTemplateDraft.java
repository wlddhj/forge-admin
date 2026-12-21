package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 租户共享的岗位设计稿。没有 Agent 编码、服务身份、运行状态或调度字段。 */
@Data
@TableName("ai_bot_template_draft")
public class AiBotTemplateDraft {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 由登录上下文赋值，显式限定查询与写入范围。 */
    private Long tenantId;
    /** 同一租户内未删除的草稿名称唯一。 */
    private String templateName;
    private String description;
    /** 提供数据范围的已部署岗位编码，不作为该草稿的可执行标识。 */
    private String sourceCode;
    /** 只保存规范化的规则和输出配置，不保存原始请求、样本或凭据。 */
    private String rulesJson;
    /** 乐观锁修订号，从 1 开始，与后续发布版本分离。 */
    private Integer revision;
    @TableField(fill = FieldFill.INSERT)
    private Long createBy;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Long updateBy;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    /** 0 为未删除，删除时使用本行主键以支持反复重建同名草稿。 */
    @TableLogic(value = "0", delval = "id")
    private Long deleted;
}
