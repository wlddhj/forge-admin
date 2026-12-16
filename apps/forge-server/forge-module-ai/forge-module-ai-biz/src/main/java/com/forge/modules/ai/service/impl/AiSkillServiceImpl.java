package com.forge.modules.ai.service.impl;

import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.skill.SkillCreatorAgent;
import com.forge.modules.ai.agent.skill.SkillImpactTracker;
import com.forge.modules.ai.agent.skill.SkillTrialRunner;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.entity.AiSkill;
import com.forge.modules.ai.entity.AiSkillAudit;
import com.forge.modules.ai.entity.AiSkillVersion;
import com.forge.modules.ai.mapper.AiSkillAuditMapper;
import com.forge.modules.ai.mapper.AiSkillMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 平台技能中心，仅访问三张全局表。 */
@Service
@Primary
public class AiSkillServiceImpl
        extends AbstractSkillServiceImpl<AiSkill, AiSkillVersion, AiSkillAudit> {

    /** 在构造时固定数据表与权限范围，请求不能切换存储范围。 */
    public AiSkillServiceImpl(AiSkillMapper skills, AiSkillVersionMapper versions,
            AiSkillAuditMapper audits, TenantProperties tenants, SkillTrialRunner trials,
            SkillImpactTracker impacts, TransactionTemplate transactions, ObjectMapper json,
            AgentRuntime runtime, SkillCreatorAgent creator) {
        super(skills, versions, audits, tenants, trials, impacts, transactions, json, runtime, creator,
                AiSkill.class, AiSkillVersion.class, AiSkillAudit.class,
                AiSkill::new, AiSkillVersion::new, AiSkillAudit::new, false);
    }
}
