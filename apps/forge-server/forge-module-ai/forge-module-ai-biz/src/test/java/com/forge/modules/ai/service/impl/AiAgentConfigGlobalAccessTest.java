package com.forge.modules.ai.service.impl;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 校验配置共享以后各部署模式的编辑边界。 */
class AiAgentConfigGlobalAccessTest {

    private final AiAgentConfigMapper mapper = mock(AiAgentConfigMapper.class);
    private final TenantProperties tenants = new TenantProperties();
    private final AiAgentConfigServiceImpl service =
            new AiAgentConfigServiceImpl(mapper, new ObjectMapper(), tenants, mock(AgentCatalog.class),
                    new AgentSkillCatalog(mock(AiSkillVersionMapper.class), mock(TenantSkillCatalog.class)));

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void tenantAdministratorCannotModifyGlobalConfig() {
        login(1);
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.update(10L, new AiAgentConfig())).getCode());
        verifyNoInteractions(mapper);
    }

    @Test
    void skillDirectoryAndBindingsAreRestrictedToGlobalEditors() {
        login(1);
        assertEquals(403, assertThrows(BusinessException.class, () -> service.getSkills(10L)).getCode());
        var change = new AgentSkillUpdateRequest(List.of(), List.of("action-list@1"));
        assertEquals(403, assertThrows(BusinessException.class, () -> service.updateSkills(10L, change)).getCode());
        verifyNoInteractions(mapper);
    }

    @Test
    void platformAdministratorCanModifyGlobalConfig() {
        login(2);
        updateStatus();
    }

    @Test
    void singleTenantDeploymentKeepsExistingEditBehavior() {
        tenants.setEnable(false);
        login(1);
        updateStatus();
    }

    private void updateStatus() {
        var previous = new AiAgentConfig();
        previous.setId(10L);
        previous.setStatus(1);
        when(mapper.selectOne(any())).thenReturn(previous);
        var update = new AiAgentConfig();
        update.setStatus(0);
        service.update(10L, update);
        assertEquals(0, previous.getStatus());
        verify(mapper).updateById(previous);
    }

    private void login(int accountType) {
        var user = new UserContext();
        user.setUserId(7L);
        user.setAccountType(accountType);
        UserContext.set(user);
    }
}
