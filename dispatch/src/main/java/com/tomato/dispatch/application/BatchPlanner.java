package com.tomato.dispatch.application;

/** Decides whether a second order fits the trip of a rider who has not collected their first order yet. */
final class BatchPlanner {

    static final double MAX_PICKUP_GAP_KM = 0.5;
    static final double MAX_DROPOFF_GAP_KM = 1.5;
    static final double MAX_EXTRA_KM = 2.0;

    record Point(double lat, double lng) {}
    record Trip(Point pickup, Point dropoff) {}

    private BatchPlanner() {}

    static boolean fits(Trip first, Trip second) {
        return km(first.pickup(), second.pickup()) <= MAX_PICKUP_GAP_KM
                && km(first.dropoff(), second.dropoff()) <= MAX_DROPOFF_GAP_KM
                && worstExtraKm(first, second) <= MAX_EXTRA_KM;
    }

    /** Extra distance for the customer who loses most, using the better drop-off order. First pickup stays first. */
    static double worstExtraKm(Trip first, Trip second) {
        double betweenPickups = km(first.pickup(), second.pickup());
        double directFirst = km(first.pickup(), first.dropoff());
        double directSecond = km(second.pickup(), second.dropoff());
        double betweenDropoffs = km(first.dropoff(), second.dropoff());

        double toFirst = km(second.pickup(), first.dropoff());
        double firstThenSecond = Math.max(betweenPickups + toFirst - directFirst,
                toFirst + betweenDropoffs - directSecond);
        double secondThenFirst = betweenPickups + directSecond + betweenDropoffs - directFirst;
        return Math.min(firstThenSecond, secondThenFirst);
    }

    static double km(Point a, Point b) {
        double dLat = Math.toRadians(b.lat() - a.lat());
        double dLng = Math.toRadians(b.lng() - a.lng());
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat())) * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * 6371.0 * Math.asin(Math.min(1.0, Math.sqrt(h)));
    }
}
