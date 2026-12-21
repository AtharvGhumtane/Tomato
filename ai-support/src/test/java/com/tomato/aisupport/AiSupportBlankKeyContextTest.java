package com.tomato.aisupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(properties = "GEMINI_API_KEY=")
class AiSupportBlankKeyContextTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextStartsCleanlyWithBlankGeminiApiKey() {
        assertNotNull(context.getBean("supportService"));
    }
}
