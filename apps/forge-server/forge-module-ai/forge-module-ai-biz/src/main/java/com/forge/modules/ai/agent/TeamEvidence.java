package com.forge.modules.ai.agent;

import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;

import java.util.List;

/** 成员执行、总结和历史来源读取共用的交付权限。历史记录无法代替当前的角色、工具与文档权限。 */
public final class TeamEvidence {
    private TeamEvidence() {}

    /** 外部查询既不能作为交接输入，也不能在收到内部结论后用于外发。 */
    public static boolean external(String name) {
        return name.startsWith("mcp_") || "http_fetch".equals(name);
    }

    /** own 仅指实际执行该工具的成员。其他接收方不能继承审批，文档须逐条命中原坐标和内容指纹。 */
    public static boolean readable(ToolRegistry registry, ToolExecutionContext caller, boolean own, String name, Object refs) {
        if (!registry.isAllowed(name, null) || !own && (external(name) || registry.requiresApproval(List.of(name)))) {
            return false;
        }
        registry.checkReplay(name, caller);
        if (!DocumentSearchTool.CODE.equals(name)) return true;
        if (!(refs instanceof String raw)) return false;
        int count = AgentJson.readCommand(raw, DocumentSearchTool.SearchResult.class).citations().size();
        return count > 0 && registry.evidence(raw).size() == count;
    }
}
