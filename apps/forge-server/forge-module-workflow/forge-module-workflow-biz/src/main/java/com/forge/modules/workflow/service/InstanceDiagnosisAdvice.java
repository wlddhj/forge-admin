package com.forge.modules.workflow.service;

import java.util.List;

/**
 * 根据只读诊断信号补充排查建议，由启动模块接入文本模型。
 */
public interface InstanceDiagnosisAdvice {

    /**
     * 生成可选的排查建议。模型不可用时返回空字符串。
     *
     * @param category 由诊断服务确定的分类
     * @param deliveries 仅包含投递成败、HTTP 状态码和重试次数
     */
    String suggest(String category, List<DeliverySignal> deliveries);

    /** 提供给模型的投递信号，缺少 HTTP 响应时状态码为空。 */
    record DeliverySignal(boolean success, Integer httpStatus, Integer retries) {
    }
}
