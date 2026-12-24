package com.tomato.order;

import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.security.KeyPair;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

/** Menus, search and reviews over HTTP with real signed tokens. Messaging is not needed here, so it stays off. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "OUTBOX_POLL_MS=600000", "spring.rabbitmq.listener.simple.auto-startup=false"})
class MenuAndReviewTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final KeyPair USER_KEYS = Jwts.SIG.RS256.keyPair().build();
    private static final KeyPair SERVICE_KEYS = Jwts.SIG.RS256.keyPair().build();
    private static volatile boolean authWorks = true;

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws IOException {
        String userKey = publicKeyFile(USER_KEYS), serviceKey = publicKeyFile(SERVICE_KEYS);
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        // Far fewer connections than parallel requests: a request that needs two at once would get stuck
        r.add("spring.datasource.hikari.maximum-pool-size", () -> "3");
        r.add("spring.datasource.hikari.connection-timeout", () -> "5000");
        r.add("JWT_USER_PUBLIC_KEY_PATH", () -> userKey);
        r.add("SERVICE_JWT_PUBLIC_KEY_PATH", () -> serviceKey);
        r.add("AUTH_BASE_URL", MenuAndReviewTest::startAuth);
    }

    /** Stands in for Auth: answers with a name only for a request that carries the caller's token. */
    private static String startAuth() {
        try {
            HttpServer auth = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            auth.createContext("/api/auth/me", exchange -> {
                boolean known = authWorks && exchange.getRequestHeaders().getFirst("Authorization").startsWith("Bearer ey");
                byte[] body = "{\"id\":\"cust_1\",\"name\":\"Asha Rao\",\"email\":\"asha@example.com\"}".getBytes();
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(known ? 200 : 503, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            auth.start();
            return "http://localhost:" + auth.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String publicKeyFile(KeyPair keys) throws IOException {
        Path file = Files.createTempFile("tomato-test", ".pem");
        file.toFile().deleteOnExit();
        Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(keys.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----\n");
        return file.toString();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private final String customer = token("cust_1", "CUSTOMER");
    private final String owner = token("owner_1", "RESTAURANT");
    private final String admin = token("admin_1", "ADMIN");

    private record Reply(int status, JsonNode body) {
        String message() { return body.path("error").path("message").asString(); }
    }

    @BeforeEach
    void reset() {
        jdbc.execute("""
                DELETE FROM review; DELETE FROM order_audit; DELETE FROM order_item; DELETE FROM request_key; DELETE FROM outbox;
                DELETE FROM orders; DELETE FROM menu_item WHERE restaurant_id LIKE 'r\\_%'; DELETE FROM restaurant WHERE id LIKE 'r\\_%';
                """);
        assertEquals(200, provision("r_new", "owner_1", "Dadar 100% Veg_Home", 19.02, 72.84, true).status());
    }

    // ---------- Menu

    @Test
    void aNewRestaurantIsListedOnceItHasADish() {
        assertTrue(names("?q=dadar").isEmpty());
        JsonNode mine = get("/api/restaurants/mine", owner).body().path("restaurants");
        assertEquals("r_new", mine.get(0).path("id").asString());
        assertEquals(0, mine.get(0).path("menu").size());

        Reply added = addDish("Misal pav", 90);
        assertEquals(201, added.status());
        assertEquals(1, added.body().path("id").asInt());
        assertEquals(2, addDish("Poha", 50).body().path("id").asInt());
        assertEquals(List.of("Dadar 100% Veg_Home"), names("?q=dadar"));
    }

    @Test
    void dishesCanBeEditedAndRemoved() {
        addDish("Misal pav", 90);
        assertEquals(204, put("/api/restaurants/r_new/menu/1", owner, dish("Misal pav", 110, false)).status());
        JsonNode changed = get("/api/restaurants/mine", owner).body().path("restaurants").get(0).path("menu").get(0);
        assertEquals(110, changed.path("price").asInt());
        assertFalse(changed.path("available").asBoolean());

        assertEquals(409, addDish("MISAL PAV", 95).status(), "Two dishes with one name would be ambiguous in an order");
        addDish("Poha", 50);
        assertEquals(409, put("/api/restaurants/r_new/menu/2", owner, dish("Misal pav", 50, true)).status());

        assertEquals(204, send("DELETE", "/api/restaurants/r_new/menu/1", owner, null).status());
        assertEquals(404, send("DELETE", "/api/restaurants/r_new/menu/1", owner, null).status());
        assertEquals(404, put("/api/restaurants/r_new/menu/99", owner, dish("Idli", 40, true)).status());
    }

    @Test
    void onlyTheOwnerEditsAMenuAndInputIsChecked() {
        String body = dish("Idli", 40, true);
        assertEquals(403, post("/api/restaurants/r_new/menu", token("owner_2", "RESTAURANT"), body).status());
        assertEquals(403, post("/api/restaurants/r_new/menu", customer, body).status());
        assertEquals(403, get("/api/restaurants/mine", customer).status());
        assertEquals(404, post("/api/restaurants/r_missing/menu", owner, body).status());
        assertEquals(400, addDish("", 40).status());
        assertEquals(400, addDish("Idli", 0).status());
        assertEquals(400, addDish("Idli", -5).status());
        assertEquals(400, addDish("x".repeat(121), 40).status());
        assertEquals(400, put("/api/restaurants/r_new/menu/abc", owner, body).status());
        assertEquals(400, post("/api/restaurants/r_new/menu", owner, "{\"section\":\"S\",\"name\":\"Idli\"}").status());
    }

    @Test
    void errorsNameTheFieldThatIsWrong() {
        Reply invalid = addDish("", 40);
        assertEquals("Invalid value for name", invalid.message());
        assertFalse(invalid.body().path("error").path("details").path("name").asString().isBlank());

        Reply wrongType = post("/api/restaurants/r_new/menu", owner,
                "{\"section\":\"S\",\"name\":\"Idli\",\"price\":\"cheap\",\"vegetarian\":true}");
        assertEquals(400, wrongType.status());
        assertEquals("Invalid value for price", wrongType.message());
    }

    @Test
    void dishesAddedAtTheSameMomentAllSurvive() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                String name = "Dish " + i;
                calls.add(() -> addDish(name, 50).status());
            }
            for (Future<Integer> f : pool.invokeAll(calls)) assertEquals(201, f.get());
        }
        assertEquals(10, jdbc.queryForObject("SELECT count(DISTINCT position) FROM menu_item WHERE restaurant_id = 'r_new'", Integer.class));
    }

    // ---------- Prices

    @Test
    void theServerDecidesThePriceOfMenuDishes() {
        assertEquals(409, order("r_new", "k0", "Misal pav", 90).status(), "A restaurant without dishes sells nothing");
        addDish("Misal pav", 90);

        Reply cheated = order("r_new", "k1", "Misal pav", 1);
        assertEquals(409, cheated.status());
        assertTrue(cheated.message().contains("is now 90"));
        assertEquals(409, order("r_new", "k2", "Free lunch", 0).status());

        Reply placed = order("r_new", "k3", "Misal pav", 90);
        assertEquals(201, placed.status());
        assertEquals(180, placed.body().path("total").asInt());

        put("/api/restaurants/r_new/menu/1", owner, dish("Misal pav", 120, false));
        assertTrue(order("r_new", "k4", "Misal pav", 120).message().contains("sold out"));
        Reply retried = order("r_new", "k3", "Misal pav", 90);
        assertEquals(201, retried.status(), "Retrying an order that was already placed must not fail");
        assertEquals(placed.body().path("id").asString(), retried.body().path("id").asString());
    }

    @Test
    void evaluationRestaurantsStillAcceptAnyDish() {
        assertEquals(200, provision("r_eval", "owner_1", "Eval Restaurant 1", 19.0, 72.8, false).status());
        assertEquals(201, order("r_eval", "k1", "Tomato meal", 250).status());
        assertFalse(names("").contains("Eval Restaurant 1"));
    }

    // ---------- Search

    @Test
    void searchFindsRestaurantsAndDishes() {
        assertEquals(4, names("").size());
        assertEquals(List.of("Matunga Dosa Press"), names("?q=dosa"));
        JsonNode byDish = get("/api/restaurants?q=vada", customer).body().path("restaurants");
        assertEquals(2, byDish.size());
        for (JsonNode r : byDish) assertEquals(1, r.path("menu").size(), "Only the matching dish is shown");
        assertTrue(names("?q=no-such-food").isEmpty());

        JsonNode biryani = get("/api/restaurants?q=mill&vegetarian=true", customer).body().path("restaurants").get(0);
        assertEquals(3, biryani.path("menu").size());
        biryani.path("menu").forEach(d -> assertTrue(d.path("vegetarian").asBoolean()));
    }

    @Test
    void searchTreatsSpecialCharactersAsText() {
        addDish("Misal pav", 90);
        assertEquals(List.of("Dadar 100% Veg_Home"), names("?q=100%25"));
        assertEquals(List.of("Dadar 100% Veg_Home"), names("?q=veg_home"));
        assertEquals(1, names("?q=_").size());
        assertTrue(names("?q=%5C").isEmpty());
        assertTrue(names("?q=%27%20OR%201=1--").isEmpty());
    }

    @Test
    void resultsAreSortedByDistanceOrRating() {
        JsonNode nearest = get("/api/restaurants?sort=DISTANCE&lat=19.069&lng=72.881", customer).body().path("restaurants");
        assertEquals("Sion Chaat Counter", nearest.get(0).path("name").asString());
        assertEquals(0.0, nearest.get(0).path("distance_km").asDouble());
        double previous = 0;
        for (JsonNode r : nearest) {
            assertTrue(r.path("distance_km").asDouble() >= previous);
            previous = r.path("distance_km").asDouble();
        }

        review(delivered("o1", "restaurant_chaat"), 3, null);
        review(delivered("o2", "restaurant_dosa"), 5, null);
        assertEquals(List.of("Matunga Dosa Press", "Sion Chaat Counter"), names("?sort=RATING").subList(0, 2));

        for (String bad : List.of("?sort=DISTANCE", "?sort=CHEAPEST", "?sort=DISTANCE&lat=95&lng=72", "?q=" + "x".repeat(101))) {
            assertEquals(400, get("/api/restaurants" + bad, customer).status(), bad);
        }
    }

    // ---------- Reviews

    @Test
    void aDeliveredOrderCanBeReviewedOnce() {
        String order = delivered("o1", "restaurant_dosa");
        assertEquals(201, review(order, 4, "  Crisp and hot  ").status());
        assertEquals(409, review(order, 1, "Changed my mind").status());
        assertEquals(201, review(delivered("o2", "restaurant_dosa"), 5, null).status());

        JsonNode dosa = get("/api/restaurants?q=matunga", customer).body().path("restaurants").get(0);
        assertEquals(4.5, dosa.path("rating").asDouble());
        assertEquals(2, dosa.path("rating_count").asInt());
        JsonNode reviews = get("/api/restaurants/restaurant_dosa/reviews", customer).body().path("reviews");
        assertEquals("Crisp and hot", reviews.get(1).path("comment").asString());
        assertEquals("Asha Rao", reviews.get(1).path("author").asString());
        assertFalse(reviews.get(1).path("created_at").asString().isEmpty());
        assertFalse(reviews.toString().contains("cust_1") || reviews.toString().contains("@"), "Only the name is public");

        JsonNode orders = get("/api/orders", customer).body().path("orders");
        assertEquals(Set.of(4, 5), Set.of(orders.get(0).path("review_stars").asInt(), orders.get(1).path("review_stars").asInt()));
    }

    @Test
    void aReviewWithoutANameIsNotSavedAndCanBeSentAgain() {
        String order = delivered("o1", "restaurant_dosa");
        authWorks = false;
        try {
            assertEquals(503, review(order, 5, null).status());
        } finally {
            authWorks = true;
        }
        assertEquals(201, review(order, 5, null).status());
    }

    @Test
    void reviewsFromBeforeNamesWereKeptAreStillListed() {
        jdbc.update("INSERT INTO review(id, order_id, restaurant_id, customer_id, stars) VALUES ('old', ?, 'restaurant_dosa', 'cust_1', 4)",
                delivered("o1", "restaurant_dosa"));
        JsonNode old = get("/api/restaurants/restaurant_dosa/reviews", customer).body().path("reviews").get(0);
        assertEquals(4, old.path("stars").asInt());
        assertTrue(old.path("author").isNull());
    }

    @Test
    void tenReviewsAtOnceForOneOrderLeaveOne() throws Exception {
        String order = delivered("o1", "restaurant_dosa");
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            Map<Integer, Integer> statuses = new TreeMap<>();
            for (Future<Integer> f : pool.invokeAll(Collections.<Callable<Integer>>nCopies(10, () -> review(order, 5, null).status()))) {
                statuses.merge(f.get(), 1, Integer::sum);
            }
            assertEquals(Map.of(201, 1, 409, 9), statuses);
        }
    }

    @Test
    void onlyTheCustomerReviewsAndOnlyAfterDelivery() {
        String order = delivered("o1", "restaurant_dosa");
        assertEquals(403, post("/api/orders/o1/review", token("cust_2", "CUSTOMER"), "{\"stars\":1}").status());
        assertEquals(403, post("/api/orders/o1/review", token("cust_1", "RIDER"), "{\"stars\":1}").status());
        assertEquals(404, review("o_missing", 5, null).status());
        for (String body : List.of("{\"stars\":0}", "{\"stars\":6}", "{}", "{\"stars\":5,\"comment\":\"" + "x".repeat(501) + "\"}")) {
            assertEquals(400, post("/api/orders/" + order + "/review", customer, body).status(), body);
        }
        for (String status : List.of("PLACED", "ACCEPTED", "READY", "PICKED_UP", "CANCELLED")) {
            jdbc.update("UPDATE orders SET status = ? WHERE id = 'o1'", status);
            assertEquals(409, review(order, 5, null).status(), status);
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM review", Integer.class));
    }

    @Test
    void adminsCanHideAReview() {
        review(delivered("o1", "restaurant_dosa"), 1, "Something abusive");
        review(delivered("o2", "restaurant_dosa"), 5, null);
        String id = jdbc.queryForObject("SELECT id FROM review WHERE stars = 1", String.class);
        String path = "/api/admin/reviews/" + id + "/visibility";
        assertEquals(403, post(path, owner, "{\"hidden\":true}").status());
        assertEquals(403, post(path, customer, "{\"hidden\":true}").status());
        assertEquals(400, post(path, admin, "{}").status());
        assertEquals(204, post(path, admin, "{\"hidden\":true}").status());

        assertEquals(1, get("/api/restaurants/restaurant_dosa/reviews", owner).body().path("reviews").size());
        assertEquals(2, get("/api/restaurants/restaurant_dosa/reviews", admin).body().path("reviews").size());
        assertEquals(5.0, get("/api/restaurants?q=matunga", customer).body().path("restaurants").get(0).path("rating").asDouble());

        assertEquals(204, post(path, admin, "{\"hidden\":false}").status());
        assertEquals(2, get("/api/restaurants/restaurant_dosa/reviews", owner).body().path("reviews").size());
        assertEquals(404, post("/api/admin/reviews/none/visibility", admin, "{\"hidden\":true}").status());
        assertEquals(404, get("/api/restaurants/none/reviews", customer).status());
    }

    // ---------- Helpers

    private String delivered(String id, String restaurant) {
        jdbc.update("""
                INSERT INTO orders(id, customer_id, restaurant_id, status, total, dropoff_lat, dropoff_lng, pickup_lat, pickup_lng, payment_state)
                VALUES (?, 'cust_1', ?, 'DELIVERED', 5, 19, 72, 19, 72, 'PAID')
                """, id, restaurant);
        return id;
    }

    private Reply review(String orderId, int stars, String comment) {
        return post("/api/orders/" + orderId + "/review", customer,
                "{\"stars\":" + stars + (comment == null ? "" : ",\"comment\":\"" + comment + "\"") + "}");
    }

    private Reply order(String restaurant, String key, String dish, long price) {
        return reply(HttpRequest.newBuilder(uri("/api/orders")).header("Authorization", "Bearer " + customer)
                .header("Idempotency-Key", key).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"restaurant_id":"%s","items":[{"name":"%s","quantity":2,"unit_price":%d}],"delivery_address":{"lat":19.08,"lng":72.88}}
                        """.formatted(restaurant, dish, price))));
    }

    private Reply provision(String id, String ownerId, String name, double lat, double lng, boolean menuRequired) {
        return post("/internal/restaurants", serviceToken(), """
                {"id":"%s","owner_identity_id":"%s","name":"%s","pickup_lat":%s,"pickup_lng":%s,"menu_required":%s}
                """.formatted(id, ownerId, name, lat, lng, menuRequired));
    }

    private Reply addDish(String name, long price) {
        return post("/api/restaurants/r_new/menu", owner, dish(name, price, true));
    }

    private static String dish(String name, long price, boolean available) {
        return "{\"section\":\"Snacks\",\"name\":\"%s\",\"description\":\"\",\"price\":%d,\"vegetarian\":true,\"available\":%s}"
                .formatted(name, price, available);
    }

    private List<String> names(String query) {
        Reply reply = get("/api/restaurants" + query, customer);
        assertEquals(200, reply.status(), query);
        return StreamSupport.stream(reply.body().path("restaurants").spliterator(), false).map(r -> r.path("name").asString()).toList();
    }

    private static String token(String id, String role) {
        return sign(USER_KEYS.getPrivate(), id, "tomato-api", Map.of("role", role));
    }

    private static String serviceToken() {
        return sign(SERVICE_KEYS.getPrivate(), "auth", "tomato-internal", Map.of("scope", "partner:provision"));
    }

    private static String sign(Key key, String subject, String audience, Map<String, String> claims) {
        return Jwts.builder().subject(subject).audience().add(audience).and().claims(claims)
                .expiration(new Date(System.currentTimeMillis() + 600_000)).signWith(key).compact();
    }

    private Reply get(String path, String token) {
        return send("GET", path, token, null);
    }

    private Reply post(String path, String token, String body) {
        return send("POST", path, token, body);
    }

    private Reply put(String path, String token, String body) {
        return send("PUT", path, token, body);
    }

    private Reply send(String method, String path, String token, String body) {
        return reply(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)));
    }

    private Reply reply(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body().isEmpty() ? JSON.nullNode() : JSON.readTree(response.body()));
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
