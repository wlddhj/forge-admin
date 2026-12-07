package com.forge.modules.workflow.dto.instance;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 当前实例的只读回调诊断。结论及排查步骤由服务端生成，AI 建议可能为空。
 *
 * @param title 诊断结论标题
 * @param findings 可追溯的事实和证据限制
 * @param nextSteps 基于现有证据的排查步骤
 * @param deliveries 可展开的投递记录
 * @param aiSuggestion 可选 AI 排查建议
 */
public record InstanceDiagnosisResponse(String title, List<String> findings, List<String> nextSteps,
                                        List<DeliveryEvidence> deliveries, String aiSuggestion) {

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
