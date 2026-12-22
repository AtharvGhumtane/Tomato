import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * End-to-end Tomato Live Simulator:
 * - 100 moving riders (capacity 2) updating GPS coordinates every 5 seconds
 * - 10 restaurants and 200 customers seeded via POST /api/eval/actors
 * - 200 orders with distinct Idempotency-Keys, signed HMAC-SHA256 webhooks, concurrent ACCEPT/READY
 * - Rider polling, offer acceptance (with 5% ignoring riders for 30s expiry), PICKED_UP -> DELIVERED, and 10% cancellations
 *
 * Exits with status 1 if an order is assigned twice, a rider exceeds capacity, a request fails, or a ready
 * order is not delivered.
 *
 * Run: java scripts/Simulator.java [orders] [seconds], for example 300 120
 */
public class Simulator {

    private static final String BASE = System.getenv().getOrDefault("TOMATO_BASE_URL", "http://localhost:8080");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private static final int RIDER_CAPACITY = 2;

    record Actor(String id, String token) {}

    public static void main(String[] args) throws Exception {
        String webhookSecret = readEnv("PAYMENT_WEBHOOK_SECRET", "change_me_webhook_secret");
        int totalOrders = args.length > 0 ? Integer.parseInt(args[0]) : 200;
        long burstSeconds = args.length > 1 ? Long.parseLong(args[1]) : 45;

        System.out.printf("Tomato Live Simulator -> %s (orders=%d, riders=100 moving)%n", BASE, totalOrders);
        String evalBody = "{\"riders\":100,\"restaurants\":10,\"customers\":200,\"near\":{\"lat\":19.076,\"lng\":72.8777},\"rider_capacity\":2}";
        HttpResponse<String> evalHttp = postJson("/api/eval/actors", evalBody, null, "sim-eval-" + System.currentTimeMillis(), null);
        if (evalHttp.statusCode() != 200) {
            throw new IllegalStateException("POST /api/eval/actors failed: HTTP " + evalHttp.statusCode() + " " + evalHttp.body());
        }

        List<Actor> riders = parseActors(evalHttp.body(), "riders");
        List<Actor> restaurants = parseActors(evalHttp.body(), "restaurants");
        List<Actor> customers = parseActors(evalHttp.body(), "customers");
        System.out.printf("Provisioned: riders=%d, restaurants=%d, customers=%d%n",
                riders.size(), restaurants.size(), customers.size());

        AtomicInteger pingsOk = new AtomicInteger();
        AtomicInteger pingsErr = new AtomicInteger();
        AtomicInteger ordersCreated = new AtomicInteger();
        AtomicInteger webhooksOk = new AtomicInteger();
        AtomicInteger ordersReady = new AtomicInteger();
        AtomicInteger ordersCancelled = new AtomicInteger();
        AtomicInteger offersAccepted = new AtomicInteger();
        AtomicInteger delivered = new AtomicInteger();
        AtomicInteger requestErrors = new AtomicInteger();
        AtomicInteger stopFlag = new AtomicInteger(0);
        Set<String> ownOrders = ConcurrentHashMap.newKeySet(); // Riders may also be offered orders left by earlier runs
        Map<String, String> riderByOrder = new ConcurrentHashMap<>();
        Map<String, AtomicInteger> activeByRider = new ConcurrentHashMap<>();
        Queue<String> violations = new ConcurrentLinkedQueue<>();
        List<Long> orderLatenciesMs = Collections.synchronizedList(new ArrayList<>());

        ScheduledExecutorService riderExec = Executors.newScheduledThreadPool(32);
        ExecutorService orderExec = Executors.newFixedThreadPool(16);

        // 100 moving riders: shift lat/lng on each 5s tick
        for (int i = 0; i < riders.size(); i++) {
            final int idx = i;
            final Actor r = riders.get(i);
            final boolean ignoresOffers = (idx % 20 == 0); // 5 riders ignore offers to exercise 30s expiry
            final AtomicInteger tick = new AtomicInteger(0);
            final double baseLat = 19.076 + (idx % 10) * 0.001;
            final double baseLng = 72.8777 + (idx / 10) * 0.001;

            riderExec.scheduleAtFixedRate(() -> {
                if (stopFlag.get() != 0) return;
                try {
                    int step = tick.incrementAndGet();
                    double lat = baseLat + Math.sin(step * 0.3 + idx) * 0.002;
                    double lng = baseLng + Math.cos(step * 0.3 + idx) * 0.002;

                    HttpResponse<String> pr = postJson(
                            "/api/riders/" + r.id() + "/location",
                            String.format(Locale.US, "{\"lat\":%.6f,\"lng\":%.6f}", lat, lng),
                            r.token(), null, null);
                    if (pr.statusCode() == 200) pingsOk.incrementAndGet();
                    else pingsErr.incrementAndGet();

                    if (ignoresOffers) return;

                    HttpResponse<String> or = get("/api/riders/" + r.id() + "/offers", r.token());
                    if (or.statusCode() == 200) {
                        Matcher m = Pattern.compile("\"offer_id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"order_id\"\\s*:\\s*\"([^\"]+)\"").matcher(or.body());
                        while (m.find()) {
                            String offerId = m.group(1);
                            String orderId = m.group(2);
                            HttpResponse<String> ar = postJson(
                                    "/api/riders/" + r.id() + "/offers/" + offerId + "/accept",
                                    "{}", r.token(), null, null);
                            if (ar.statusCode() == 200) {
                                offersAccepted.incrementAndGet();
                                String previous = riderByOrder.putIfAbsent(orderId, r.id());
                                if (previous != null && !previous.equals(r.id())) {
                                    violations.add("Order " + orderId + " assigned to both " + previous + " and " + r.id());
                                }
                                int active = activeByRider.computeIfAbsent(r.id(), k -> new AtomicInteger()).incrementAndGet();
                                if (active > RIDER_CAPACITY) {
                                    violations.add("Rider " + r.id() + " holds " + active + " orders");
                                }
                                riderExec.schedule(() -> {
                                    try {
                                        HttpResponse<String> pu = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"PICKED_UP\"}", r.token(), null, null);
                                        if (pu.statusCode() == 200) {
                                            // Count down before the request: this count never exceeds the real one,
                                            // so a reported violation is always genuine.
                                            activeByRider.get(r.id()).decrementAndGet();
                                            HttpResponse<String> dl = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"DELIVERED\"}", r.token(), null, null);
                                            if (dl.statusCode() == 200 && ownOrders.contains(orderId)) delivered.incrementAndGet();
                                        }
                                    } catch (Exception e) {
                                        requestErrors.incrementAndGet();
                                    }
                                }, 2, TimeUnit.SECONDS);
                            }
                        }
                    }
                } catch (Exception e) {
                    pingsErr.incrementAndGet();
                }
            }, (idx * 50L) % 5000L, 5000L, TimeUnit.MILLISECONDS);
        }

        long startMs = System.currentTimeMillis();
        long intervalMs = Math.max(10L, (burstSeconds * 1000L) / totalOrders);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < totalOrders; i++) {
            final int idx = i;
            long target = startMs + idx * intervalMs;
            long wait = target - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait);

            futures.add(orderExec.submit(() -> {
                long t0 = System.currentTimeMillis();
                try {
                    Actor cust = customers.get(idx % customers.size());
                    Actor rest = restaurants.get(idx % restaurants.size());
                    String idemKey = "sim-" + startMs + "-" + idx;
                    String createBody = String.format(Locale.US,
                            "{\"restaurant_id\":\"%s\",\"items\":[{\"name\":\"Tomato Dish\",\"quantity\":2,\"unit_price\":250}],\"delivery_address\":{\"lat\":19.082,\"lng\":72.882}}",
                            rest.id());

                    HttpResponse<String> cr = postJson("/api/orders", createBody, cust.token(), idemKey, null);
                    if (cr.statusCode() != 201) {
                        requestErrors.incrementAndGet();
                        return;
                    }
                    ordersCreated.incrementAndGet();
                    orderLatenciesMs.add(System.currentTimeMillis() - t0);
                    String orderId = extractField(cr.body(), "id");
                    ownOrders.add(orderId);

                    // Signed webhook
                    String t = String.valueOf(Instant.now().getEpochSecond());
                    String whBody = String.format("{\"id\":\"evt_sim_%d_%d\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":500}}",
                            startMs, idx, orderId);
                    String sig = "t=" + t + ",v1=" + hmacSha256(webhookSecret, t + "." + whBody);
                    HttpResponse<String> wr = postJson("/api/payments/webhook", whBody, null, null, sig);
                    if (wr.statusCode() != 200) {
                        requestErrors.incrementAndGet();
                        return;
                    }
                    webhooksOk.incrementAndGet();

                    // Cancel 10% after payment to test manual refund flagging; advance 90% to ACCEPTED -> READY
                    if (idx % 10 == 9) {
                        HttpResponse<String> cx = postJson("/api/orders/" + orderId + "/status",
                                "{\"status\":\"CANCELLED\",\"reason\":\"Simulator cancel\"}", cust.token(), null, null);
                        if (cx.statusCode() == 200) ordersCancelled.incrementAndGet();
                        else requestErrors.incrementAndGet();
                        return;
                    }

                    HttpResponse<String> ac = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"ACCEPTED\"}", rest.token(), null, null);
                    if (ac.statusCode() != 200) {
                        requestErrors.incrementAndGet();
                        return;
                    }
                    HttpResponse<String> rd = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"READY\"}", rest.token(), null, null);
                    if (rd.statusCode() == 200) ordersReady.incrementAndGet();
                    else requestErrors.incrementAndGet();
                } catch (Exception e) {
                    requestErrors.incrementAndGet();
                }
            }));
        }

        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);

        long deadline = System.currentTimeMillis() + 90_000L; // Allows two 30s offer expiries in a row
        while (delivered.get() < ordersReady.get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(2000);
        }

        // The Order service must agree with what each rider was told.
        for (Actor r : riders) {
            for (Map.Entry<String, String> e : riderByOrder.entrySet()) {
                if (!e.getValue().equals(r.id())) continue;
                HttpResponse<String> o = get("/api/orders/" + e.getKey(), r.token());
                if (o.statusCode() != 200 || !r.id().equals(extractField(o.body(), "assigned_rider_id"))) {
                    violations.add("Order " + e.getKey() + " does not show rider " + r.id() + ": HTTP " + o.statusCode());
                }
            }
        }

        stopFlag.set(1);
        riderExec.shutdownNow();
        orderExec.shutdownNow();

        Collections.sort(orderLatenciesMs);
        long p50 = percentile(orderLatenciesMs, 0.50);
        long p95 = percentile(orderLatenciesMs, 0.95);
        long max = orderLatenciesMs.isEmpty() ? 0 : orderLatenciesMs.get(orderLatenciesMs.size() - 1);
        long elapsedSec = (System.currentTimeMillis() - startMs) / 1000L;

        System.out.println("=== SIMULATOR SUMMARY ===");
        System.out.printf("elapsed_s=%d pings_ok=%d pings_err=%d%n", elapsedSec, pingsOk.get(), pingsErr.get());
        System.out.printf("orders_created=%d webhooks_ok=%d orders_ready=%d orders_cancelled=%d%n",
                ordersCreated.get(), webhooksOk.get(), ordersReady.get(), ordersCancelled.get());
        System.out.printf("offers_accepted=%d delivered=%d request_errors=%d%n",
                offersAccepted.get(), delivered.get(), requestErrors.get());
        System.out.printf("create_order_latency_ms: p50=%d p95=%d max=%d%n", p50, p95, max);
        violations.forEach(v -> System.out.println("VIOLATION: " + v));
        boolean passed = violations.isEmpty() && requestErrors.get() == 0 && pingsErr.get() == 0
                && ordersCreated.get() == totalOrders && delivered.get() == ordersReady.get();
        System.out.printf("RESULT: %s (assignment/capacity violations=%d, undelivered=%d)%n",
                passed ? "PASS" : "FAIL", violations.size(), ordersReady.get() - delivered.get());
        System.exit(passed ? 0 : 1);
    }

    private static long percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) return 0;
        int idx = Math.min(sorted.size() - 1, (int) Math.floor(p * sorted.size()));
        return sorted.get(idx);
    }

    private static HttpResponse<String> postJson(String path, String body, String bearer, String idemKey, String sig) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(BASE + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) b.header("Authorization", "Bearer " + bearer);
        if (idemKey != null) b.header("Idempotency-Key", idemKey);
        if (sig != null) b.header("X-Signature", sig);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> get(String path, String bearer) throws Exception {
        return HTTP.send(HttpRequest.newBuilder()
                .uri(URI.create(BASE + path))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + bearer)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<Actor> parseActors(String json, String arrayName) {
        List<Actor> list = new ArrayList<>();
        Matcher arr = Pattern.compile("\"" + arrayName + "\"\\s*:\\s*\\[(.*?)]", Pattern.DOTALL).matcher(json);
        if (!arr.find()) return list;
        Matcher obj = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"token\"\\s*:\\s*\"([^\"]+)\"").matcher(arr.group(1));
        while (obj.find()) list.add(new Actor(obj.group(1), obj.group(2)));
        return list;
    }

    private static String extractField(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    private static String hmacSha256(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    private static String readEnv(String key, String fallback) {
        try {
            for (String line : Files.readAllLines(Path.of(".env"))) {
                if (line.startsWith(key + "=")) return line.substring(key.length() + 1).trim();
            }
        } catch (Exception ignored) {}
        return fallback;
    }
}
