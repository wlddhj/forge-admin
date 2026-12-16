package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.TableName;

/** 租户私有技能审核和操作记录。复用平台字段，独立持久化并启用租户拦截器。 */
@TableName("ai_tenant_skill_audit")
public class AiTenantSkillAudit extends AiSkillAudit {
}
