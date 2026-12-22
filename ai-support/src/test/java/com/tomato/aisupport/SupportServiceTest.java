package com.tomato.aisupport;

import com.tomato.aisupport.application.BackendDataClient;
import com.tomato.aisupport.application.DelayClassifier;
import com.tomato.aisupport.application.OrderSupportTools;
import com.tomato.aisupport.application.SupportService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SupportServiceTest {

    private final DelayClassifier classifier = new DelayClassifier();

    @SuppressWarnings("unchecked")
    private ObjectProvider<ChatClient.Builder> emptyProvider() {
        ObjectProvider<ChatClient.Builder> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    @Test
    void blankApiKeyReturnsGroundedFallbackWithRealToolData() {
        BackendDataClient client = mock(BackendDataClient.class);
        when(client.fetchOrderContext("order_1", "Bearer tok")).thenReturn(Map.of(
                "id", "order_1",
                "status", "PICKED_UP",
                "total", 500,
                "restaurant_id", "restaurant_demo",
                "updated_at", "2026-12-21T12:00:00Z"
        ));
        when(client.fetchTracking("order_1", "Bearer tok")).thenReturn(Map.of(
                "order_id", "order_1",
                "status", "PICKED_UP",
                "rider_location", Map.of("lat", 19.076, "lng", 72.8777, "received_at", "2026-12-21T12:00:00Z"),
                "eta_minutes", 9,
                "stale", false,
                "as_of", "2026-12-21T12:00:05Z"
        ));

        SupportService service = new SupportService(client, classifier, emptyProvider(), "", "gemini-3.8-flash", 5);
        var resp = service.ask("order_1", "Where is my food?", "CUSTOMER", "Bearer tok");

        assertEquals("order_1", resp.order_id());
        assertEquals(List.of("order", "tracking"), resp.sources());
        assertTrue(resp.answer().contains("PICKED_UP"));
        assertTrue(resp.answer().contains("9 minutes"));
        assertTrue(resp.answer().contains("approximate estimate"));
    }

    @Test
    void geminiFailureFallsBackGracefullyToGroundedAnswer() {
        BackendDataClient client = mock(BackendDataClient.class);
        when(client.fetchOrderContext("order_2", "Bearer tok")).thenReturn(Map.of(
                "id", "order_2",
                "status", "READY",
                "total", 250,
                "restaurant_id", "restaurant_demo",
                "updated_at", "2026-12-21T12:00:00Z"
        ));
        when(client.fetchTracking("order_2", "Bearer tok")).thenReturn(null);

        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient chatClient = mock(ChatClient.class);
        when(builder.build()).thenReturn(chatClient);
        when(chatClient.prompt()).thenThrow(new RuntimeException("Gemini 503 outage"));

        @SuppressWarnings("unchecked")
        ObjectProvider<ChatClient.Builder> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(builder);

        SupportService service = new SupportService(client, classifier, provider, "test-key", "gemini-3.8-flash", 5);
        var resp = service.ask("order_2", "Why is it waiting?", "CUSTOMER", "Bearer tok");

        assertEquals("order_2", resp.order_id());
        assertEquals(List.of("order"), resp.sources());
        assertTrue(resp.answer().contains("READY"));
        assertTrue(resp.answer().contains("awaiting rider pickup"));
        assertTrue(resp.answer().contains("unavailable"));
    }

    @Test
    void geminiSuccessUsesAuthorizedResponse() {
        BackendDataClient client = mock(BackendDataClient.class);
        when(client.fetchOrderContext("order_3", "Bearer tok")).thenReturn(Map.of(
                "id", "order_3",
                "status", "ACCEPTED",
                "total", 400,
                "restaurant_id", "restaurant_demo",
                "updated_at", "2026-12-21T12:00:00Z"
        ));

        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient chatClient = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec reqSpec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        when(builder.build()).thenReturn(chatClient);
        when(chatClient.prompt()).thenReturn(reqSpec);
        when(reqSpec.system(anyString())).thenReturn(reqSpec);
        when(reqSpec.user(anyString())).thenReturn(reqSpec);
        when(reqSpec.tools(any())).thenReturn(reqSpec);
        when(reqSpec.call()).thenReturn(callSpec);
        when(callSpec.content()).thenReturn("Your order is accepted and being prepared.");

        @SuppressWarnings("unchecked")
        ObjectProvider<ChatClient.Builder> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(builder);

        SupportService service = new SupportService(client, classifier, provider, "test-key", "gemini-3.8-flash", 5);
        var resp = service.ask("order_3", "Status?", "CUSTOMER", "Bearer tok");

        assertEquals("Your order is accepted and being prepared.", resp.answer());
        assertEquals("order_3", resp.order_id());
    }

    @Test
    void toolsBlockCrossOrderAccessAndEnforceCallLimit() {
        BackendDataClient client = mock(BackendDataClient.class);
        Map<String, Object> order = Map.of("id", "order_1", "status", "PLACED", "total", 100, "restaurant_id", "r1");
        OrderSupportTools tools = new OrderSupportTools("order_1", "Bearer tok", client, classifier, order);

        var denied = tools.getOrderDetails("order_OTHER");
        assertEquals(false, denied.get("available"));

        tools.getOrderDetails("order_1");
        tools.getOrderDetails("order_1");
        tools.getOrderDetails("order_1");
        var limitHit = tools.getOrderDetails("order_1"); // 5th call (including denied)
        assertEquals(false, limitHit.get("available"));
    }

    @Test
    void nonCustomerRoleIsForbidden() {
        BackendDataClient client = mock(BackendDataClient.class);
        SupportService service = new SupportService(client, classifier, emptyProvider(), "", "gemini-3.8-flash", 5);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.ask("order_1", "Hi", "RIDER", "Bearer tok"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void askWithoutOrderIdReturnsGroundedRequestForOrderId() {
        BackendDataClient client = mock(BackendDataClient.class);
        SupportService service = new SupportService(client, classifier, emptyProvider(), "", "gemini-3.8-flash", 5);

        var response = service.ask(null, "Where is my order?", "CUSTOMER", "Bearer tok");

        assertNull(response.order_id());
        assertTrue(response.sources().isEmpty());
        assertTrue(response.answer().contains("include your order_id"));
        verify(client, never()).fetchOrderContext(any(), any());
    }

    @Test
    void askWithoutOrderIdUsesMostRecentOrder() {
        BackendDataClient client = mock(BackendDataClient.class);
        when(client.fetchLatestOrderContext("Bearer tok")).thenReturn(Map.of(
                "id", "order_9", "status", "ACCEPTED", "total", 400, "restaurant_id", "r1"));
        SupportService service = new SupportService(client, classifier, emptyProvider(), "", "gemini-3.8-flash", 5);

        var response = service.ask(null, "Where is my order?", "CUSTOMER", "Bearer tok");

        assertEquals("order_9", response.order_id());
        assertTrue(response.answer().startsWith("About your most recent order order_9: "));
        assertTrue(response.answer().contains("ACCEPTED"));
    }

    @Test
    void modelAnswerThatInventsStatusIsReplacedByVerifiedAnswer() {
        assertEquals("Rejected", askModel("Good news, your order has been delivered!"));
        assertEquals("Rejected", askModel("It is PICKED_UP."));
        assertEquals("Rejected", askModel("Your order is accepted and arrives in 7 minutes."));
        assertEquals("Order status: ACCEPTED. The kitchen is working on it.", askModel("The kitchen is working on it."));
        assertEquals("It is accepted but has not been picked up yet.", askModel("It is accepted but has not been picked up yet."));
    }

    private String askModel(String modelAnswer) {
        BackendDataClient client = mock(BackendDataClient.class);
        when(client.fetchOrderContext("order_3", "Bearer tok")).thenReturn(Map.of(
                "id", "order_3", "status", "ACCEPTED", "total", 400, "restaurant_id", "r1"));
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(chatClient.prompt().system(anyString()).user(anyString()).tools(any()).call().content()).thenReturn(modelAnswer);
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(chatClient);
        @SuppressWarnings("unchecked")
        ObjectProvider<ChatClient.Builder> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(builder);
        String answer = new SupportService(client, classifier, provider, "test-key", "m", 5)
                .ask("order_3", "Status?", "CUSTOMER", "Bearer tok").answer();
        return answer.contains("Generated directly from verified") ? "Rejected" : answer;
    }

    @Test
    void delayCategoryRequiresAdminAndReturnsClassifierResult() {
        BackendDataClient client = mock(BackendDataClient.class);
        when(client.fetchOrderContext("order_4", "Bearer admin")).thenReturn(Map.of(
                "status", "READY",
                "restaurant_id", "restaurant_demo"));
        when(client.fetchTracking("order_4", "Bearer admin")).thenReturn(null);
        SupportService service = new SupportService(client, classifier, emptyProvider(), "", "gemini-3.8-flash", 5);

        var response = service.delayCategory("order_4", "ADMIN", "Bearer admin");

        assertEquals("AWAITING_RIDER", response.category());
        assertEquals("order_4", response.order_id());
        ResponseStatusException forbidden = assertThrows(ResponseStatusException.class,
                () -> service.delayCategory("order_4", "CUSTOMER", "Bearer user"));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());
    }
}
