package com.forge.modules.ai.service.impl;

import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.skill.SkillCreatorAgent;
import com.forge.modules.ai.agent.skill.SkillImpactTracker;
import com.forge.modules.ai.agent.skill.SkillTrialRunner;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiTenantSkill;
import com.forge.modules.ai.entity.AiTenantSkillAudit;
import com.forge.modules.ai.entity.AiTenantSkillVersion;
import com.forge.modules.ai.mapper.AiTenantSkillAuditMapper;
import com.forge.modules.ai.mapper.AiTenantSkillMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AiTenantSkillService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 租户技能中心，工作稿、版本、操作记录均按租户隔离。 */
@Service("tenantSkillService")
public class AiTenantSkillServiceImpl
        extends AbstractSkillServiceImpl<AiTenantSkill, AiTenantSkillVersion, AiTenantSkillAudit> implements AiTenantSkillService {

    /** 在构造时固定数据表与权限范围，请求不能切换存储范围。 */
    public AiTenantSkillServiceImpl(AiTenantSkillMapper skills, AiTenantSkillVersionMapper versions,
            AiTenantSkillAuditMapper audits, TenantProperties tenants, SkillTrialRunner trials,
            SkillImpactTracker impacts, TransactionTemplate transactions, ObjectMapper json,
            AgentRuntime runtime, SkillCreatorAgent creator) {
        super(skills, versions, audits, tenants, trials, impacts, transactions, json, runtime, creator,
                AiTenantSkill.class, AiTenantSkillVersion.class, AiTenantSkillAudit.class,
                AiTenantSkill::new, AiTenantSkillVersion::new, AiTenantSkillAudit::new, true);
    }

    /** 初始编辑记录保留反查编号，要求与候选的终态更新在同一事务内完成。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public Long createFromExperience(SkillDtos.Draft draft, long candidateId) {
        return createDraft(draft, "采纳经验候选 #" + candidateId);
    }
}
