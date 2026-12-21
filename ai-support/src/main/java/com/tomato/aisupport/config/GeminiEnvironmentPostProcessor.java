package com.tomato.aisupport.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * Disables Spring AI Google GenAI chat autoconfiguration cleanly when GEMINI_API_KEY is blank,
 * so ai-support starts and serves deterministic tool-grounded fallback responses without a dummy key.
 */
public class GeminiEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String apiKey = environment.getProperty("GEMINI_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            environment.getPropertySources().addFirst(
                    new MapPropertySource("geminiBlankKeyDisable", Map.of(
                            "spring.ai.model.chat", "none",
                            "spring.ai.chat.client.enabled", "false")));
        }
    }
}
