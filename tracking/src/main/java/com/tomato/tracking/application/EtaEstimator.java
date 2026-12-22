package com.tomato.tracking.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EtaEstimator {

    private final double speedKmh;
    private final double roadFactor;
    private final int bufferMin;

    public EtaEstimator(
            @Value("${tomato.eta.speed-kmh:20}") double speedKmh,
            @Value("${tomato.eta.road-factor:1.4}") double roadFactor,
            @Value("${tomato.eta.buffer-min:2}") int bufferMin) {
        this.speedKmh = speedKmh;
        this.roadFactor = roadFactor;
        this.bufferMin = bufferMin;
    }

    /**
     * Until the order is picked up the rider still has to go through the restaurant, so the pickup point is
     * required; without it the result is null rather than an estimate that is known to be too short.
     */
    public Integer estimateMinutes(String status, Double riderLat, Double riderLng,
                                   Double pickupLat, Double pickupLng, Double dropoffLat, Double dropoffLng) {
        if (riderLat == null || riderLng == null || dropoffLat == null || dropoffLng == null) {
            return null;
        }
        double straightKm;
        if ("PICKED_UP".equals(status)) {
            straightKm = haversineKm(riderLat, riderLng, dropoffLat, dropoffLng);
        } else if (pickupLat == null || pickupLng == null) {
            return null;
        } else {
            straightKm = haversineKm(riderLat, riderLng, pickupLat, pickupLng)
                    + haversineKm(pickupLat, pickupLng, dropoffLat, dropoffLng);
        }
        double travelMin = (straightKm * roadFactor / Math.max(1.0, speedKmh)) * 60.0;
        return (int) Math.ceil(travelMin) + bufferMin;
    }

    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
