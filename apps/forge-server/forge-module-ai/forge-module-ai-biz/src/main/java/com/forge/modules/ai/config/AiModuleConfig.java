package com.forge.modules.ai.config;

import com.forge.common.exception.BusinessException;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AI模块配置属性
 */
@Data
@Component
@ConfigurationProperties(prefix = "ai")
public class AiModuleConfig {

    /**
     * LLM 客户端配置
     */
    private Client client = new Client();

    /**
     * 模型配置
     */
    private Models models = new Models();

    /**
     * 是否启用AI模块
     */
    private Boolean enabled = true;

    /** 模块停用时阻止所有上游模型请求，包括 Agent 绑定模型和手动健康探测。 */
    public void requireEnabled() {
        if (!Boolean.TRUE.equals(enabled)) {
            throw new BusinessException("AI 模型调用已停用");
        }
    }

    /**
     * LLM 客户端配置类（调用上游 OpenAI 兼容端点）
     */
    @Data
    public static class Client {
        /**
         * 连接超时时间（毫秒）
         */

        /**
         * 读超时时间（毫秒）
         */
        private Integer readTimeout = 60000;

        /**
         * 决策类调用超时（毫秒，独立收紧；多模态仍用 readTimeout）
         */
        private Integer decisionTimeout = 45000;

        /**
         * 总结类流式聚合超时（毫秒，默认 60s，替代原 3 分钟硬编码）
         */
        private Integer summaryTimeout = 60000;

        /**
         * failover 备用模型并行竞速数（1=保持串行尝试）
         */
        private Integer failoverParallelism = 2;

        /**
         * 模型健康负缓存 TTL（毫秒，近期失败的模型在 failover 中跳过；<=0 按默认 60000）
         */
        private Integer healthCacheTtlMs = 60000;

        /**
         * 原生流式请求「建连+响应头」超时（毫秒，默认 120s）。
         * 上游思考模型按 key 排队时响应头会迟到（实测 26~60s+ 可放行），
         * 60s 默认会误杀本来能成功的请求；决策流另有 decision-timeout 独立收紧不受此值放大影响
         */
        private Integer streamHeadersTimeout = 120000;
    }

    /**
     * 模型配置类
     */
    @Data
    public static class Models {
        /**
         * 默认模型编码
         */
        private String defaultModel = "deepseek-chat";

        /**
         * 默认温度参数
         */
        private Double defaultTemperature = 0.7;

        /**
         * 默认最大Token数
         */
        private Integer defaultMaxTokens = 4096;

        /**
         * 是否启用缓存
         */
        private Boolean cacheEnabled = true;

        /**
         * 缓存过期时间（秒）
         */
        private Integer cacheExpireSeconds = 3600;
    }
}