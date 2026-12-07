package com.forge.modules.workflow.dto.instance;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 当前实例的只读回调诊断。结论由服务端结合查证结果验证后生成。
 *
 * @param title 诊断结论标题
 * @param findings 可追溯的事实和证据限制
 * @param nextSteps 基于现有证据的排查步骤
 * @param deliveries 可展开的投递记录
 * @param aiSuggestion 兼容旧版本的可选建议字段
 * @param diagnosisMode 最终采用的模式，AGENT 表示模型的结论已得到证据验证
 * @param steps 本次实际执行的核验与查询，保持执行顺序
 * @param citedRecordIds 最终结论引用的原始审计主键
 * @param runId 统一 Agent 运行 ID，规则独立运行时为空
 */
public record InstanceDiagnosisResponse(String title, List<String> findings, List<String> nextSteps,
                                        List<DeliveryEvidence> deliveries, String aiSuggestion,
                                        DiagnosisMode diagnosisMode, List<DiagnosisStep> steps,
                                        List<String> citedRecordIds, String runId) {

    /** 由模型选择工具且验证了结论，或由服务端规则得出诊断结论。 */
    public enum DiagnosisMode {
        AGENT,
        RULE
    }

    /**
     * 实际执行的一步。来源为 AGENT 时由模型选择工具，来源为 RULE 时由系统执行。
     *
     * @param title 核验或工具名称
     * @param summary 经服务端生成的结果摘要
     * @param source 触发本次操作的来源
     */
    public record DiagnosisStep(String title, String summary, DiagnosisMode source) {
    }

    /**
     * 回调审计行的诊断投影。使用字符串 ID 保留长整数精度。
     *
     * @param recordId 投递记录主键
     * @param callbackName 投递时记录的回调名称
     * @param statusLabel 投递结果
     * @param httpStatus 最后一次 HTTP 状态码，未收到响应时为空
     * @param retryCount 重试次数
     * @param createTime 投递开始时间
     */
    public record DeliveryEvidence(String recordId, String callbackName, String statusLabel,
                                   Integer httpStatus, Integer retryCount, LocalDateTime createTime) {
    }
}
