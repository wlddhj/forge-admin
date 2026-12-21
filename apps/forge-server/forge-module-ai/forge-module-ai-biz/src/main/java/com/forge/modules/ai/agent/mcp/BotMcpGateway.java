package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.api.agent.McpBotTemplate.Item;
import com.forge.modules.ai.api.agent.McpBotTemplate.Snapshot;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Trial;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Outcome;
import com.forge.modules.ai.entity.AiBotExecution;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.function.Supplier;

/** 管理员验证和已领取的巡检共用服务身份。外部查询不继承个人角色、个人数据或对话权限。 */
@Service
@RequiredArgsConstructor
public class BotMcpGateway {
    private final BotIdentityService identities;
    private final McpService mcp;

    /** 人工确认后原子准入，外部调用只返回验证状态。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Outcome trial(long id, Trial request) {
        var permit = identities.reserveTrial(id, request);
        return asService(() -> mcp.botQuery(permit, () -> identities.recheck(permit), null));
    }

    /** 仅由岗位工作线程传入已领取的尝试和实时授权检查。逐项准入，任一失败都不向模型交付部分结果。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Snapshot patrol(AiBotExecution attempt, Runnable guard) {
        return asService(() -> {
            var items = new ArrayList<Item>();
            for (int index = 0; ; index++) {
                guard.run();
                var permit = identities.reservePatrol(attempt, index);
                var result = mcp.botQuery(permit, () -> {
                    guard.run();
                    identities.recheck(permit);
                }, raw -> items.add(GitHubSnapshot.read(permit.tool().name(), raw)));
                // 调用失败也要区分身份失效与外部故障，前者须暂停岗位。
                guard.run();
                if (!result.success()) throw new BusinessException(502, "GitHub 列表查询未完成，请核对 MCP 调用记录");
                if (permit.remaining() == 1) return new Snapshot(permit.tool().form().repository(), items);
            }
        });
    }

    /** 只保留业务租户。任何权限检查恢复的负责人均须在发出请求前退出。 */
    private <T> T asService(Supplier<T> work) {
        var user = UserContext.get();
        var authentication = SecurityContextHolder.getContext();
        try {
            UserContext.clear();
            SecurityContextHolder.clearContext();
            return work.get();
        } finally {
            if (user == null) UserContext.clear();
            else UserContext.set(user);
            SecurityContextHolder.setContext(authentication);
        }
    }
}
