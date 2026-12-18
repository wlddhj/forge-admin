package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 按租户和 Agent 隔离的工具授权或个人知识库。撤权保留原行，避免旧版本重新生效。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_agent_access")
public class AiAgentAccess extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 团队专家与独立运行使用相同的 Agent 编号。 */
    private Long agentId;
    /** 零为租户工具策略，正数为该用户自己的知识库。 */
    private Long userId;
    /** 工具编码数组或文档编号数组。空数组明确禁用，禁止回退到默认授权。 */
    private String grantsJson;
    /** 仅租户白名单保存工具编码到审批策略的映射。旧记录为空时沿用工具默认声明。 */
    private String approvalJson;
    /** 乐观锁版本从 1 开始。 */
    private Integer revision;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
