package com.tomato.tracking;

import com.tomato.tracking.application.EtaEstimator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EtaEstimatorTest {

    private final EtaEstimator estimator = new EtaEstimator(20.0, 1.4, 2);

    @Test
    void returnsNullWhenInputsMissing() {
        assertNull(estimator.estimateMinutes("PICKED_UP", null, 72.8, null, null, 19.08, 72.88));
        assertNull(estimator.estimateMinutes("PICKED_UP", 19.07, 72.8, null, null, null, 72.88));
    }

    @Test
    void computesEstimatedMinutesWithRoadFactorAndBuffer() {
        // ~1.11 km haversine * 1.4 = 1.55 km; at 20 km/h => ~4.67 min => ceil 5 + 2 buffer = 7 min
        Integer eta = estimator.estimateMinutes("PICKED_UP", 19.076, 72.8777, null, null, 19.086, 72.8777);
        assertNotNull(eta);
        assertEquals(7, eta);
    }

    @Test
    void samePointReturnsBufferOnly() {
        assertEquals(2, estimator.estimateMinutes("PICKED_UP", 19.076, 72.8777, null, null, 19.076, 72.8777));
    }

    @Test
    void beforePickupTheTripGoesThroughTheRestaurant() {
        // Rider is already at the customer's door, but the food is 1.11 km away: there and back.
        assertEquals(12, estimator.estimateMinutes("READY", 19.076, 72.8777, 19.086, 72.8777, 19.076, 72.8777));
        assertEquals(2, estimator.estimateMinutes("PICKED_UP", 19.076, 72.8777, 19.086, 72.8777, 19.076, 72.8777));
    }

    @Test
    void beforePickupWithoutRestaurantLocationThereIsNoEstimate() {
        assertNull(estimator.estimateMinutes("READY", 19.076, 72.8777, null, null, 19.086, 72.8777));
    }
}
