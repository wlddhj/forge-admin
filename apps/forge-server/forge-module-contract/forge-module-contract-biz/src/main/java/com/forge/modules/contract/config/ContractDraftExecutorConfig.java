package com.forge.modules.contract.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/** 为多轮合同起草单独分配有限的工作线程，与每轮 Agent 自身的执行池隔离。 */
@Configuration(proxyBeanMethods = false)
public class ContractDraftExecutorConfig {
    /** 长稿满载时拒绝新请求，避免把模型调用压到 HTTP 请求线程。 */
    @Bean("contractDraftExecutor")
    public ThreadPoolTaskExecutor contractDraftExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("contract-draft-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        return executor;
    }
}
