package com.tomato.aisupport;

import com.google.genai.Client;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "GEMINI_API_KEY=test-key")
class GeminiClientContextTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void ourSingleTryClientReplacesTheDefaultOne() {
        assertEquals(1, context.getBeanNamesForType(Client.class).length);
        assertTrue(context.containsBean("geminiConfig"));
        assertNotNull(context.getBean(ChatClient.Builder.class));
    }
}
