package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;

import java.util.List;

/**
 * 服务端在业务鉴权后构造的 Agent 请求。
 *
 * @param agentCode 已登记的业务 Agent 编码
 * @param input 可发送至模型的输入
 * @param scope 由服务端绑定的身份、来源和资源
 * @param tools 当前业务授权范围内开放的工具实例
 * @param jsonObjectOutput 无工具的类型化业务运行是否请求原生 JSON 对象格式
 */
public record AgentRunRequest(String agentCode, String input, ToolExecutionContext scope, List<AgentTool> tools,
                              boolean jsonObjectOutput) {

    /** 旧入口沿用默认输出格式。 */
    public AgentRunRequest(String agentCode, String input, ToolExecutionContext scope, List<AgentTool> tools) {
        this(agentCode, input, scope, tools, false);
    }

    /** 固定本次运行可使用的工具快照。 */
    public AgentRunRequest {
        tools = List.copyOf(tools);
    }
}
