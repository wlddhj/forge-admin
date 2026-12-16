package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.TableName;

/** 租户私有技能不可变版本。复用平台字段，独立持久化并启用租户拦截器。 */
@TableName("ai_tenant_skill_version")
public class AiTenantSkillVersion extends AiSkillVersion {
}
