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
 * Phase 4 live load test through the Gateway:
 * - Seeds 100 riders (cap 2), 10 restaurants, 50 customers via POST /api/eval/actors
 * - Starts 100 riders pinging POST /api/riders/:id/location every 5 seconds
 * - 10 riders (idx % 10 == 0) intentionally ignore offers so 30s expiry triggers live
 * - 90 riders poll GET /api/riders/:id/offers, accept offers, and deliver after ~4s
 * - Creates 300 orders (with paid webhook + ACCEPT + READY) over ~120 seconds (2.5 orders/sec)
 * - Waits up to 45s post-burst so 30s expiries and remaining deliveries complete cleanly
 *
 * Run: java scripts/LoadTestPhase4.java 300 120
 */
public class LoadTestPhase4 {

    private static final String BASE = "http://localhost:8080";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    record Actor(String id, String token) {}

    public static void main(String[] args) throws Exception {
        String webhookSecret = readEnv("PAYMENT_WEBHOOK_SECRET", "change_me_webhook_secret");
        int orderCount = args.length > 0 ? Integer.parseInt(args[0]) : 300;
        long durationSeconds = args.length > 1 ? Long.parseLong(args[1]) : 120;

        System.out.printf("Seeding 100 riders (cap 2), 10 restaurants, 50 customers via %s/api/eval/actors ...%n", BASE);
        String evalBody = "{\"riders\":100,\"restaurants\":10,\"customers\":50,\"near\":{\"lat\":19.076,\"lng\":72.8777},\"rider_capacity\":2}";
        String evalResp = postJson("/api/eval/actors", evalBody, null, null, null).body();

        List<Actor> riders = parseActors(evalResp, "riders");
        List<Actor> restaurants = parseActors(evalResp, "restaurants");
        List<Actor> customers = parseActors(evalResp, "customers");
        System.out.printf("Seeded: riders=%d restaurants=%d customers=%d%n", riders.size(), restaurants.size(), customers.size());
        if (riders.isEmpty() || restaurants.isEmpty() || customers.isEmpty()) {
            throw new IllegalStateException("Eval actor seeding failed: " + evalResp.substring(0, Math.min(300, evalResp.length())));
        }

        AtomicInteger pingsOk = new AtomicInteger();
        AtomicInteger pingsErr = new AtomicInteger();
        AtomicInteger ordersCreated = new AtomicInteger();
        AtomicInteger ordersReady = new AtomicInteger();
        AtomicInteger ordersErr = new AtomicInteger();
        AtomicInteger offersAccepted = new AtomicInteger();
        AtomicInteger offersAcceptOther = new AtomicInteger();
        AtomicInteger deliveredCount = new AtomicInteger();
        AtomicInteger stopFlag = new AtomicInteger(0);

        ScheduledExecutorService riderExec = Executors.newScheduledThreadPool(32);
        ExecutorService orderExec = Executors.newFixedThreadPool(16);

        // 100 riders ping every 5s; 10 riders (idx % 10 == 0) ignore offers to test 30s expiry live
        for (int i = 0; i < riders.size(); i++) {
            final int idx = i;
            final Actor r = riders.get(i);
            final boolean ignoresOffers = (idx % 10 == 0);
            final double lat = 19.076 + (idx % 10) * 0.001;
            final double lng = 72.8777 + (idx / 10) * 0.001;
            riderExec.scheduleAtFixedRate(() -> {
                if (stopFlag.get() != 0) return;
                try {
                    HttpResponse<String> pr = postJson(
                            "/api/riders/" + r.id() + "/location",
                            String.format(Locale.US, "{\"lat\":%.6f,\"lng\":%.6f}", lat, lng),
                            r.token(), null, null);
                    if (pr.statusCode() == 200) pingsOk.incrementAndGet();
                    else pingsErr.incrementAndGet();

                    if (ignoresOffers) {
                        return; // Leave offers pending so 30s expiry worker triggers and reassigns
                    }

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
                                riderExec.schedule(() -> {
                                    try {
                                        HttpResponse<String> pu = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"PICKED_UP\"}", r.token(), null, null);
                                        if (pu.statusCode() == 200) {
                                            HttpResponse<String> dl = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"DELIVERED\"}", r.token(), null, null);
                                            if (dl.statusCode() == 200) deliveredCount.incrementAndGet();
                                        }
                                    } catch (Exception ignored) {}
                                }, 3, TimeUnit.SECONDS);
                            } else {
                                offersAcceptOther.incrementAndGet();
                            }
                        }
                    }
                } catch (Exception e) {
                    pingsErr.incrementAndGet();
                }
            }, (idx * 50L) % 5000L, 5000L, TimeUnit.MILLISECONDS);
        }

        long startMs = System.currentTimeMillis();
        long intervalMs = Math.max(10L, (durationSeconds * 1000L) / orderCount);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < orderCount; i++) {
            final int idx = i;
            long targetTime = startMs + idx * intervalMs;
            long sleep = targetTime - System.currentTimeMillis();
            if (sleep > 0) Thread.sleep(sleep);

            futures.add(orderExec.submit(() -> {
                try {
                    Actor cust = customers.get(idx % customers.size());
                    Actor rest = restaurants.get(idx % restaurants.size());
                    String idemKey = "load-" + startMs + "-" + idx;
                    String createBody = String.format(Locale.US,
                            "{\"restaurant_id\":\"%s\",\"items\":[{\"name\":\"Tomato Load\",\"quantity\":1,\"unit_price\":250}],\"delivery_address\":{\"lat\":19.08,\"lng\":72.88}}",
                            rest.id());
                    HttpResponse<String> cr = postJson("/api/orders", createBody, cust.token(), idemKey, null);
                    if (cr.statusCode() != 201) {
                        ordersErr.incrementAndGet();
                        return;
                    }
                    ordersCreated.incrementAndGet();
                    String orderId = extractField(cr.body(), "id");

                    String t = String.valueOf(Instant.now().getEpochSecond());
                    String whBody = String.format("{\"id\":\"evt_load_%d_%d\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":250}}",
                            startMs, idx, orderId);
                    String sig = "t=" + t + ",v1=" + hmacSha256(webhookSecret, t + "." + whBody);
                    HttpResponse<String> wr = postJson("/api/payments/webhook", whBody, null, null, sig);
                    if (wr.statusCode() != 200) {
                        ordersErr.incrementAndGet();
                        return;
                    }

                    HttpResponse<String> ac = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"ACCEPTED\"}", rest.token(), null, null);
                    if (ac.statusCode() != 200) {
                        ordersErr.incrementAndGet();
                        return;
                    }
                    HttpResponse<String> rd = postJson("/api/orders/" + orderId + "/status", "{\"status\":\"READY\"}", rest.token(), null, null);
                    if (rd.statusCode() == 200) ordersReady.incrementAndGet();
                    else ordersErr.incrementAndGet();
                } catch (Exception e) {
                    ordersErr.incrementAndGet();
                }
            }));
        }

        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);

        // Wait up to 45s so any offers held by the 10 ignoring riders hit 30s expiry and get reassigned & delivered
        long drainDeadline = System.currentTimeMillis() + 45_000L;
        while (deliveredCount.get() < ordersReady.get() && System.currentTimeMillis() < drainDeadline) {
            Thread.sleep(2000);
        }

        stopFlag.set(1);
        riderExec.shutdownNow();
        orderExec.shutdownNow();

        long elapsedSec = (System.currentTimeMillis() - startMs) / 1000L;
        System.out.printf("DONE in %ds%n", elapsedSec);
        System.out.printf("pings_ok=%d pings_err=%d%n", pingsOk.get(), pingsErr.get());
        System.out.printf("orders_created=%d orders_ready=%d orders_err=%d%n", ordersCreated.get(), ordersReady.get(), ordersErr.get());
        System.out.printf("offers_accepted=%d offers_accept_other=%d delivered=%d%n", offersAccepted.get(), offersAcceptOther.get(), deliveredCount.get());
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
