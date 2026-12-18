package com.forge.modules.ai.agent.assistant;

import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

/** 个人助手只组合当前身份已有的对话、记忆和经验权限。后台恢复身份后也要重新判断。 */
public final class AssistantAccess {
    private AssistantAccess() {}

    /** 不使用角色或管理员豁免，所有列出的权限都必须具备。 */
    public static boolean has(String... required) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
                && auth.getAuthorities().stream().map(a -> a.getAuthority()).toList().containsAll(List.of(required));
    }

    /** 个人方法沿用 4B+ 本人查看权限，附加还需要当前助手入口。 */
    public static boolean methods() {
        return has("ai:assistant:query", "ai:experience:submit", "ai:agent:query");
    }
}
