package com.tomato.aisupport;

import com.tomato.aisupport.application.DelayClassifier;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DelayClassifierTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private final DelayClassifier classifier = new DelayClassifier();

    @Test
    void latenessDependsOnTimeInCurrentStatus() {
        assertDelay("AWAITING_RESTAURANT", false, order("ACCEPTED", 20));
        assertDelay("AWAITING_RESTAURANT", true, order("ACCEPTED", 21));
    }

    @Test
    void unpaidOrderIsNotBlamedOnTheRestaurant() {
        Map<String, Object> order = order("PLACED", 1);
        assertDelay("AWAITING_RESTAURANT", false, order);
        order.put("payment_state", "UNPAID");
        assertDelay("AWAITING_PAYMENT", false, order);
    }

    @Test
    void readyOrderDistinguishesNoRiderFromRiderOnTheWay() {
        Map<String, Object> order = order("READY", 5);
        assertDelay("AWAITING_RIDER", true, order);
        order.put("assigned_rider_id", "rider_1");
        assertDelay("RIDER_TO_RESTAURANT", false, order);
    }

    @Test
    void unknownStartTimeMakesNoLatenessClaim() {
        assertFalse(classifier.classify(Map.of("status", "READY"), null, NOW).containsKey("delayed"));
    }

    private void assertDelay(String category, boolean delayed, Map<String, Object> order) {
        Map<String, Object> result = classifier.classify(order, null, NOW);
        assertEquals(category, result.get("category"));
        assertEquals(delayed, result.get("delayed"));
    }

    private Map<String, Object> order(String status, long minutesAgo) {
        return new HashMap<>(Map.of("status", status, "payment_state", "PAID", "assigned_rider_id", "",
                "status_since", NOW.minusSeconds(minutesAgo * 60).toString()));
    }
}
