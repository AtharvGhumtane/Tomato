package com.tomato.tracking.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class SubscriptionRegistry {

    public record SubEntry(SseEmitter emitter, Instant tokenExp) {}

    private final Map<String, List<SubEntry>> subscriptions = new ConcurrentHashMap<>();
    private final TrackingService trackingService;
    private final ObjectMapper objectMapper;

    public SubscriptionRegistry(TrackingService trackingService, ObjectMapper objectMapper) {
        this.trackingService = trackingService;
        this.objectMapper = objectMapper;
    }

    public SseEmitter register(String orderId, Instant tokenExp, TrackingService.TrackingSnapshot initialSnapshot) {
        SseEmitter emitter = new SseEmitter(0L);
        SubEntry entry = new SubEntry(emitter, tokenExp);
        subscriptions.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(entry);

        Runnable cleanup = () -> remove(orderId, entry);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(e -> cleanup.run());

        sendEvent(orderId, entry, "snapshot", initialSnapshot);
        return emitter;
    }

    public void broadcastUpdate(String orderId, TrackingService.TrackingSnapshot snapshot) {
        List<SubEntry> list = subscriptions.get(orderId);
        if (list == null || list.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (SubEntry entry : list) {
            if (entry.tokenExp() != null && now.isAfter(entry.tokenExp())) {
                entry.emitter().complete();
                remove(orderId, entry);
                continue;
            }
            sendEvent(orderId, entry, "update", snapshot);
        }
    }

    public boolean hasSubscribers() {
        return !subscriptions.isEmpty();
    }

    public Set<String> getActiveOrderIds() {
        return Set.copyOf(subscriptions.keySet());
    }

    @Scheduled(fixedDelay = 15000)
    public void sendHeartbeatsAndRefresh() {
        Instant now = Instant.now();
        for (Map.Entry<String, List<SubEntry>> mapEntry : subscriptions.entrySet()) {
            String orderId = mapEntry.getKey();
            List<SubEntry> list = mapEntry.getValue();
            if (list.isEmpty()) {
                continue;
            }
            TrackingService.TrackingSnapshot fresh = trackingService.buildSnapshotFromProjection(orderId);
            for (SubEntry sub : list) {
                if (sub.tokenExp() != null && now.isAfter(sub.tokenExp())) {
                    sub.emitter().complete();
                    remove(orderId, sub);
                    continue;
                }
                try {
                    sub.emitter().send(SseEmitter.event().comment("heartbeat"));
                    if (fresh != null) {
                        sendEvent(orderId, sub, "update", fresh);
                    }
                } catch (Exception e) {
                    remove(orderId, sub);
                }
            }
        }
    }

    private void sendEvent(String orderId, SubEntry entry, String eventName, TrackingService.TrackingSnapshot snapshot) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("orderId", snapshot.order_id());
            payload.put("status", snapshot.status());
            if (snapshot.rider_location() != null) {
                payload.put("riderLocation", Map.of(
                        "lat", snapshot.rider_location().lat(),
                        "lng", snapshot.rider_location().lng(),
                        "receivedAt", snapshot.rider_location().received_at()
                ));
            } else {
                payload.put("riderLocation", null);
            }
            payload.put("etaMinutes", snapshot.eta_minutes());
            payload.put("etaEstimated", snapshot.eta_estimated());
            payload.put("stale", snapshot.stale());
            entry.emitter().send(SseEmitter.event()
                    .name(eventName)
                    .data(objectMapper.writeValueAsString(payload)));
        } catch (Exception e) {
            remove(orderId, entry);
        }
    }

    private void remove(String orderId, SubEntry entry) {
        List<SubEntry> list = subscriptions.get(orderId);
        if (list != null) {
            list.remove(entry);
            if (list.isEmpty()) {
                subscriptions.remove(orderId, list);
            }
        }
    }
}
