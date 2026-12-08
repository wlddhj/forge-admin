package com.forge.modules.ai.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * LLM 客户端配置
 *
 * <p>同步短文本复用 JDK HTTP 连接池。需要增量的请求由 SSE 客户端或 Spring AI SDK 处理。
 */
@Configuration
@RequiredArgsConstructor
public class AiClientConfig {

    /** 单次文本生成共享 HTTPS 连接池；每次请求仍有独立的总时限。 */
    @Bean
    public HttpClient aiCompletionHttpClient() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10)).build();
    }

    /**
     * 通用 RestTemplate（system 模块 AppAuthService 等使用）
     */
    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }
}
