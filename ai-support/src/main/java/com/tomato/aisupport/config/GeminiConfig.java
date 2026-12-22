package com.tomato.aisupport.config;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Gemini client that sends each request once. SupportService decides about a second try;
 * hidden retries here would use up the per-minute quota and hide the real error.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "google-genai", matchIfMissing = true)
public class GeminiConfig {

    @Bean
    public Client googleGenAiClient(
            @Value("${GEMINI_API_KEY}") String apiKey,
            @Value("${tomato.ai.timeout-seconds:8}") int timeoutSeconds) {
        return Client.builder()
                .apiKey(apiKey)
                .httpOptions(HttpOptions.builder()
                        .timeout(timeoutSeconds * 1000)
                        .retryOptions(HttpRetryOptions.builder().attempts(1))
                        .build())
                .build();
    }
}
