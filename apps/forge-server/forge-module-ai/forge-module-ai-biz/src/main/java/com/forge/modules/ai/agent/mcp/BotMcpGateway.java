package com.forge.modules.ai.agent.mcp;

import com.forge.common.utils.UserContext;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Trial;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Outcome;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 仅验证已保存的 BOT 服务身份。管理员授权本次操作，外部查询不继承其角色、个人数据或 Agent 权限。 */
@Service
@RequiredArgsConstructor
public class BotMcpGateway {
    private final BotIdentityService identities;
    private final McpService mcp;

    /** 原子准入后挂起个人上下文，仅保留业务租户和本次许可。整个网络阶段不持有业务事务。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Outcome trial(long id, Trial request) {
        var permit = identities.reserveTrial(id, request);
        var user = UserContext.get();
        var authentication = SecurityContextHolder.getContext();
        try {
            UserContext.clear();
            SecurityContextHolder.clearContext();
            return mcp.botTrial(permit, () -> identities.recheck(permit));
        } finally {
            UserContext.set(user);
            SecurityContextHolder.setContext(authentication);
        }
    }
}
