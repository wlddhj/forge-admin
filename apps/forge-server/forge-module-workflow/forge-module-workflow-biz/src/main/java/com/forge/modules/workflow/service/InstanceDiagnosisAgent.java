package com.forge.modules.workflow.service;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 工作流当前实例的只读查证入口。适配器通过 AI 公共契约运行授权工具。
 */
public interface InstanceDiagnosisAgent {

    /**
     * 根据工具结果选择下一步。工具能力仅限当前已授权且已结束的实例。
     *
     * @param scope 服务端确定的发起者、租户和实例范围
     * @param evidence 本次授权取证与业务验收规则
     * @return 本次运行、实际取得的证据和可用的诊断结论，无法启动时返回 null 以便规则补查
     */
    Investigation investigate(Scope scope, EvidenceAccess evidence);

    /** read 在工具线程按范围取证。verifiedSummary 在原请求线程验收结论，证据不足时返回 null。 */
    record EvidenceAccess(Function<Tool, Evidence> read, BiFunction<Conclusion, List<Observation>, String> verifiedSummary) {
    }

    /** 调用方通过工作流访问控制后绑定的执行范围。 */
    record Scope(Long userId, Long tenantId, String instanceId) {
    }

    /** 模型投影、工作流结构化证据和可审计摘要。 */
    record Evidence(Map<String, Object> modelData, Object value, String summary) {
    }

    /** 运行实际取得的工具证据，按调用顺序返回。 */
    record Observation(Tool tool, Evidence evidence) {
    }

    /** 可用的运行 ID 及证据在规则补查时也保留。 */
    record Investigation(Long runId, Conclusion conclusion, List<Observation> observations) {
    }

    /** 可用于诊断的工具。实例、时间窗口和流程标识均由服务端绑定。 */
    enum Tool {
        TERMINAL_DELIVERIES,
        CALLBACK_SUBSCRIPTIONS
    }

    /** 诊断重点需经服务端对照已取得的证据验证。 */
    enum Focus {
        DELIVERY_FAILED,
        DELIVERY_SUCCEEDED,
        DELIVERY_NEEDS_VERIFICATION,
        NO_DELIVERY_RECORD,
        NO_MATCHING_SUBSCRIPTION
    }

    /** 模型最终选择，证据引用为当次发给模型的临时编号。 */
    record Conclusion(Focus focus, List<String> references) {
    }

    /** 可传给模型的单条投递信号，缺少 HTTP 响应时状态码为空。 */
    record DeliverySignal(String reference, boolean success, Integer httpStatus, Integer retries) {
    }
}
