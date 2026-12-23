package com.tomato.auth;

import com.sun.net.httpserver.HttpServer;
import com.tomato.auth.config.DemoDataRunner;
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
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the real service over HTTP. One local server stands in for Google, Order and Dispatch. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountFlowTest {

    private static final String PASSWORD = "correct horse";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final List<String> partnerCalls = new CopyOnWriteArrayList<>();
    private static volatile boolean partnersDown;
    private static volatile Map<String, Object> googleClaims = Map.of();
    private static volatile Map<String, String> googleRequest = Map.of();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws IOException {
        String stub = "http://localhost:" + startStub();
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("ADMIN_PASSWORD", () -> "admin-test-password");
        r.add("DEMO_DATA_ENABLED", () -> "true");
        r.add("ORDER_BASE_URL", () -> stub);
        r.add("DISPATCH_BASE_URL", () -> stub);
        r.add("GOOGLE_TOKEN_URL", () -> stub + "/token");
        r.add("GOOGLE_CLIENT_ID", () -> "client-1");
        r.add("GOOGLE_CLIENT_SECRET", () -> "secret-1");
        r.add("WEB_BASE_URL", () -> "https://tomato.example");
    }

    private static int startStub() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/internal", exchange -> {
            partnerCalls.add(exchange.getRequestURI().getPath() + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(partnersDown ? 500 : 200, -1);
            exchange.close();
        });
        server.createContext("/token", exchange -> {
            googleRequest = Arrays.stream(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&"))
                    .map(p -> p.split("=", 2))
                    .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
            String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(googleClaims));
            byte[] body = JSON.writeValueAsBytes(Map.of("id_token", "e30." + payload + ".sig"));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server.getAddress().getPort();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient(); // Does not follow redirects

    private record Reply(int status, JsonNode body, HttpResponse<String> raw) {
        String token() { return body.path("token").asString(); }
        String message() { return body.path("error").path("message").asString(); }
    }

    @BeforeEach
    void reset() {
        jdbc.execute("DELETE FROM partner_application; DELETE FROM identity WHERE account_id IS NOT NULL; DELETE FROM account; DELETE FROM google_login");
        partnerCalls.clear();
        partnersDown = false;
    }

    // ---------- Sign-up and login

    @Test
    void customerSignsUpLogsInAndSeesTheirProfile() {
        Reply signUp = signUp("Asha Rao", " Asha@Example.com ".strip(), "CUSTOMER", "");
        assertEquals(201, signUp.status());
        assertEquals("CUSTOMER", claim(signUp.token(), "role"));

        Reply login = logIn("ASHA@example.com", PASSWORD);
        assertEquals(200, login.status());
        assertEquals(claim(signUp.token(), "sub"), claim(login.token(), "sub"), "The id, and so the order history, must stay the same");
        assertEquals(3600, login.body().path("expires_in").asInt());

        JsonNode me = get("/api/auth/me", login.token()).body();
        assertEquals("Asha Rao", me.path("name").asString());
        assertEquals("asha@example.com", me.path("email").asString());
        assertTrue(me.path("has_password").asBoolean());
        assertEquals("APPROVED", me.path("roles").get(0).path("status").asString());
    }

    @Test
    void anEmailCanBeUsedOnlyOnce() {
        assertEquals(201, signUp("Asha", "asha@example.com", "CUSTOMER", "").status());
        Reply again = signUp("Other", "ASHA@EXAMPLE.COM", "RIDER", ",\"vehicle\":\"SCOOTER\"");
        assertEquals(409, again.status());
        assertTrue(again.message().contains("already has an account"));
    }

    @Test
    void twentySignUpsAtOnceCreateOneAccount() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            List<Callable<Integer>> calls = Collections.nCopies(20, () -> signUp("Race", "race@example.com", "CUSTOMER", "").status());
            Map<Integer, Long> statuses = new TreeMap<>();
            for (Future<Integer> f : pool.invokeAll(calls)) statuses.merge(f.get(), 1L, Long::sum);
            assertEquals(Map.of(201, 1L, 409, 19L), statuses);
        }
        assertEquals(1, count("account"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM identity WHERE account_id IS NOT NULL", Integer.class));
    }

    @Test
    void badSignUpsAreRejected() {
        assertEquals(400, signUp("Eve", "eve@example.com", "ADMIN", "").status());
        assertEquals(400, signUp("Eve", "eve@example.com", "OWNER", "").status());
        assertEquals(400, signUp("Eve", "not-an-email", "CUSTOMER", "").status());
        assertEquals(400, signUp(" ", "eve@example.com", "CUSTOMER", "").status());
        assertEquals(400, signUp("Eve", "eve@example.com", "RIDER", "").status());
        assertEquals(400, signUp("Eve", "eve@example.com", "RIDER", ",\"vehicle\":\"HORSE\"").status());
        assertEquals(400, signUp("Eve", "eve@example.com", "RESTAURANT", "").status());
        assertEquals(400, signUp("Eve", "eve@example.com", "RESTAURANT", ",\"restaurant\":{\"name\":\"X\",\"lat\":95,\"lng\":72}").status());
        assertEquals(400, signUp("Eve", "eve@example.com", "RESTAURANT", ",\"restaurant\":{\"name\":\"X\"}").status());
        for (String password : List.of("short", "é".repeat(40))) { // 40 characters, but 80 bytes
            assertEquals(400, post("/api/auth/signup", null, "{\"name\":\"Eve\",\"email\":\"eve@example.com\",\"role\":\"CUSTOMER\",\"password\":\"" + password + "\"}").status());
        }
        assertEquals(0, count("account"), "A rejected sign-up must leave nothing behind");
    }

    @Test
    void wrongLoginsLookTheSameAndTakeSimilarTime() {
        signUp("Asha", "asha@example.com", "CUSTOMER", "");
        Reply wrongPassword = logIn("asha@example.com", "wrong password");
        Reply unknown = logIn("nobody@example.com", "wrong password");
        assertEquals(401, wrongPassword.status());
        assertEquals(401, unknown.status());
        assertEquals(wrongPassword.message(), unknown.message());

        assertTrue(medianMillis("nobody@example.com") > medianMillis("asha@example.com") / 3,
                "An unknown login must not be answered noticeably faster");
    }

    private long medianMillis(String login) {
        long[] times = new long[7];
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            logIn(login, "wrong password");
            times[i] = (System.nanoTime() - start) / 1_000_000;
        }
        Arrays.sort(times);
        return times[times.length / 2];
    }

    @Test
    void demoAndAdminLoginsStillWorkButCannotBeChanged() {
        Reply demo = logIn("demo-customer", "demo1234");
        assertEquals(200, demo.status());
        assertEquals("customer_demo", claim(demo.token(), "sub"));
        assertEquals("demo-customer", get("/api/auth/me", demo.token()).body().path("name").asString());
        assertEquals(403, post("/api/auth/me", demo.token(), "{\"name\":\"Mine now\"}").status());
        assertEquals(403, changePassword(demo.token(), "demo1234", "another password").status());
        assertEquals(403, post("/api/auth/roles", demo.token(), "{\"role\":\"RIDER\",\"vehicle\":\"BICYCLE\"}").status());

        assertEquals("ADMIN", claim(admin(), "role"));
        assertEquals(403, post("/api/auth/roles", admin(), "{\"role\":\"CUSTOMER\"}").status());
    }

    // ---------- Profile

    @Test
    void nameAndPasswordCanBeChanged() {
        String token = signUp("Asha", "asha@example.com", "CUSTOMER", "").token();
        assertEquals("Asha R", post("/api/auth/me", token, "{\"name\":\" Asha R \"}").body().path("name").asString());
        assertEquals(400, post("/api/auth/me", token, "{\"name\":\"\"}").status());

        assertEquals(403, changePassword(token, "not my password", "brand new password").status());
        assertEquals(400, changePassword(token, PASSWORD, "short").status());
        assertEquals(204, changePassword(token, PASSWORD, "brand new password").status());
        assertEquals(401, logIn("asha@example.com", PASSWORD).status());
        assertEquals(200, logIn("asha@example.com", "brand new password").status());
    }

    @Test
    void profileNeedsAValidToken() {
        assertEquals(401, get("/api/auth/me", "not.a.token").status());
        String token = signUp("Asha", "asha@example.com", "CUSTOMER", "").token();
        String[] parts = token.split("\\.");
        String forged = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"admin_demo\",\"role\":\"ADMIN\",\"aud\":[\"tomato-api\"]}".getBytes(StandardCharsets.UTF_8));
        assertEquals(401, get("/api/admin/applications", parts[0] + "." + forged + "." + parts[2]).status());
    }

    // ---------- Several roles

    @Test
    void aRiderCanAlsoOrderFoodWithSeparateHistory() {
        String rider = signUp("Ravi", "ravi@example.com", "RIDER", ",\"vehicle\":\"MOTORCYCLE\"").token();
        Reply added = post("/api/auth/roles", rider, "{\"role\":\"CUSTOMER\"}");
        assertEquals(201, added.status());
        String customer = added.token();
        assertEquals("CUSTOMER", claim(customer, "role"));
        assertNotEquals(claim(rider, "sub"), claim(customer, "sub"));
        assertEquals(2, get("/api/auth/me", customer).body().path("roles").size());

        assertEquals(409, post("/api/auth/roles", rider, "{\"role\":\"CUSTOMER\"}").status());
        assertEquals(400, post("/api/auth/roles", rider, "{\"role\":\"ADMIN\"}").status());
        assertEquals(404, post("/api/auth/switch", rider, "{\"role\":\"RESTAURANT\"}").status());

        assertEquals("CUSTOMER", claim(logIn("ravi@example.com", PASSWORD).token(), "role"), "Login continues in the last used role");
        assertEquals(claim(rider, "sub"), claim(post("/api/auth/switch", customer, "{\"role\":\"RIDER\"}").token(), "sub"));
        assertEquals("RIDER", claim(logIn("ravi@example.com", PASSWORD).token(), "role"));
    }

    // ---------- Approval

    @Test
    void approvingARiderCreatesThemInDispatchOnce() {
        String rider = signUp("Ravi", "ravi@example.com", "RIDER", ",\"vehicle\":\"SCOOTER\"").token();
        String id = claim(rider, "sub");
        assertEquals("PENDING", roleStatus(rider));
        assertTrue(partnerCalls.isEmpty(), "Nothing may be created before approval");

        JsonNode waiting = get("/api/admin/applications", admin()).body().path("applications");
        assertEquals(1, waiting.size());
        assertEquals("Ravi", waiting.get(0).path("name").asString());
        assertEquals("SCOOTER", waiting.get(0).path("vehicle").asString());

        assertEquals(204, decide(id, true, null).status());
        assertEquals("APPROVED", roleStatus(rider));
        assertEquals(1, partnerCalls.size());
        assertTrue(partnerCalls.get(0).startsWith("/internal/riders") && partnerCalls.get(0).contains(id));
        assertFalse(partnerCalls.get(0).contains("lat"), "A new rider must not appear online");

        assertEquals(409, decide(id, false, "changed my mind").status());
        assertEquals(1, partnerCalls.size());
        assertEquals(0, get("/api/admin/applications", admin()).body().path("applications").size());
        assertEquals(1, get("/api/admin/applications?status=APPROVED", admin()).body().path("applications").size());
    }

    @Test
    void aRejectedRestaurantCanApplyAgain() {
        String details = ",\"restaurant\":{\"name\":\"Dadar Lunch Home\",\"lat\":19.02,\"lng\":72.84}";
        String owner = signUp("Meera", "meera@example.com", "RESTAURANT", details).token();
        String id = claim(owner, "sub");
        assertEquals(409, post("/api/auth/roles", owner, "{\"role\":\"RESTAURANT\"" + details + "}").status());

        assertEquals(204, decide(id, false, "Wrong map location").status());
        assertTrue(partnerCalls.isEmpty());
        JsonNode role = get("/api/auth/me", owner).body().path("roles").get(0);
        assertEquals("REJECTED", role.path("status").asString());
        assertEquals("Wrong map location", role.path("reason").asString());

        Reply again = post("/api/auth/roles", owner, "{\"role\":\"RESTAURANT\"" + details.replace("19.02", "19.03") + "}");
        assertEquals(201, again.status());
        assertEquals(id, claim(again.token(), "sub"));
        assertEquals(204, decide(id, true, null).status());
        assertTrue(partnerCalls.get(0).startsWith("/internal/restaurants") && partnerCalls.get(0).contains("19.03"));
        assertTrue(partnerCalls.get(0).contains("\"menu_required\":true"));
    }

    @Test
    void approvalStaysPendingWhenTheOtherServiceIsDown() {
        String rider = signUp("Ravi", "ravi@example.com", "RIDER", ",\"vehicle\":\"SCOOTER\"").token();
        partnersDown = true;
        assertEquals(503, decide(claim(rider, "sub"), true, null).status());
        assertEquals("PENDING", roleStatus(rider));
        partnersDown = false;
        assertEquals(204, decide(claim(rider, "sub"), true, null).status());
    }

    @Test
    void twoAdminsCannotDecideDifferently() throws Exception {
        String id = claim(signUp("Ravi", "ravi@example.com", "RIDER", ",\"vehicle\":\"SCOOTER\"").token(), "sub");
        String admin = admin();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Reply> yes = pool.submit(() -> post("/api/admin/applications/" + id + "/decision", admin, "{\"approve\":true}"));
            Future<Reply> no = pool.submit(() -> post("/api/admin/applications/" + id + "/decision", admin, "{\"approve\":false}"));
            assertEquals(Set.of(204, 409), Set.of(yes.get().status(), no.get().status()));
        }
    }

    @Test
    void viewOnlyAdminsSeeApplicationsWithHiddenEmails() {
        String rider = signUp("Ravi", "ravi@example.com", "RIDER", ",\"vehicle\":\"SCOOTER\"").token();
        String reviewer = logIn("demo-reviewer", "demo1234").token();
        assertEquals("ADMIN", claim(reviewer, "role"));
        assertEquals("true", claim(reviewer, "read_only"));

        JsonNode seen = get("/api/admin/applications", reviewer).body().path("applications").get(0);
        assertEquals(claim(rider, "sub"), seen.path("id").asString());
        assertEquals("r•••@example.com", seen.path("email").asString());
        assertEquals("ravi@example.com",
                get("/api/admin/applications", admin()).body().path("applications").get(0).path("email").asString());
    }

    @Test
    void demoDataCanBeAddedTwiceAndTurnedOff() {
        for (int i = 0; i < 2; i++) {
            new DemoDataRunner(jdbc, true).run(null);
            assertEquals(2, get("/api/admin/applications", admin()).body().path("applications").size());
        }
        new DemoDataRunner(jdbc, false).run(null);
        assertEquals(401, logIn("demo-reviewer", "demo1234").status());
        new DemoDataRunner(jdbc, true).run(null);
        assertEquals(200, logIn("demo-reviewer", "demo1234").status());
        assertEquals(401, logIn("meera.joshi@example.com", "demo1234").status());
    }

    @Test
    void onlyAdminsReviewApplications() {
        assertEquals(400, get("/api/admin/applications?status=LATER", admin()).status());
        String rider = signUp("Ravi", "ravi@example.com", "RIDER", ",\"vehicle\":\"SCOOTER\"").token();
        assertEquals(403, get("/api/admin/applications", rider).status());
        assertEquals(403, post("/api/admin/applications/" + claim(rider, "sub") + "/decision", rider, "{\"approve\":true}").status());
        assertEquals(404, decide("rider_missing", true, null).status());
        assertEquals("PENDING", roleStatus(rider));
    }

    // ---------- Google

    @Test
    void newPersonSignsUpWithGoogleAndLogsInAgain() throws Exception {
        String login = googleLogin("g-1", "New@Example.com", Map.of());
        assertEquals("client-1", googleRequest.get("client_id"));
        assertEquals("https://tomato.example/api/auth/google/callback", googleRequest.get("redirect_uri"));

        Reply first = finish(login, "{}");
        assertEquals("SIGN_UP", first.body().path("next").asString());
        assertEquals("new@example.com", first.body().path("email").asString());
        Reply created = finish(login, "{\"role\":{\"role\":\"CUSTOMER\"}}");
        assertEquals("DONE", created.body().path("next").asString());
        String token = created.body().path("session").path("token").asString();
        assertFalse(get("/api/auth/me", token).body().path("has_password").asBoolean());
        assertEquals(401, finish(login, "{}").status(), "A login code works once");
        assertEquals(409, changePassword(token, "anything", "brand new password").status());
        assertEquals(401, logIn("new@example.com", "anything").status());

        Reply back = finish(googleLogin("g-1", "renamed@example.com", Map.of()), "{}");
        assertEquals(claim(token, "sub"), claim(back.body().path("session").path("token").asString(), "sub"),
                "Google's id identifies the person even if their email changes");
    }

    @Test
    void googleCannotCreateAnAdmin() throws Exception {
        assertEquals(400, finish(googleLogin("g-1", "eve@example.com", Map.of()), "{\"role\":{\"role\":\"ADMIN\"}}").status());
        assertEquals(0, count("account"));
    }

    @Test
    void existingAccountIsLinkedOnlyWithItsPassword() throws Exception {
        String original = signUp("Asha", "asha@example.com", "CUSTOMER", "").token();
        String login = googleLogin("g-2", "asha@example.com", Map.of());
        assertEquals("LINK", finish(login, "{}").body().path("next").asString());
        assertEquals("LINK", finish(login, "{\"role\":{\"role\":\"CUSTOMER\"}}").body().path("next").asString());
        assertEquals(403, finish(login, "{\"password\":\"wrong password\"}").status());
        assertFalse(get("/api/auth/me", original).body().path("google_linked").asBoolean());

        Reply linked = finish(login, "{\"password\":\"" + PASSWORD + "\"}");
        assertEquals(claim(original, "sub"), claim(linked.body().path("session").path("token").asString(), "sub"));
        assertTrue(get("/api/auth/me", original).body().path("google_linked").asBoolean());
        assertEquals(200, logIn("asha@example.com", PASSWORD).status());
        assertEquals("DONE", finish(googleLogin("g-2", "asha@example.com", Map.of()), "{}").body().path("next").asString());
        assertEquals(409, finish(googleLogin("g-3", "asha@example.com", Map.of()), "{\"password\":\"" + PASSWORD + "\"}").status());
    }

    @Test
    void untrustworthyGoogleAnswersAreRefused() throws Exception {
        for (Map<String, Object> bad : List.<Map<String, Object>>of(
                Map.of("aud", "another-app"), Map.of("iss", "https://evil.example"), Map.of("nonce", "replayed"),
                Map.of("exp", Instant.now().getEpochSecond() - 5), Map.of("email_verified", false))) {
            assertNull(googleLogin("g-1", "eve@example.com", bad), "Accepted " + bad);
        }
        HttpResponse<String> forged = send(HttpRequest.newBuilder(uri("/api/auth/google/callback?code=c&state=guess"))
                .header("Cookie", startGoogle().cookie()));
        assertTrue(forged.headers().firstValue("Location").orElseThrow().endsWith("/login?google=failed"));
        assertEquals(401, finish("made-up-code", "{}").status());
        assertEquals(0, count("google_login"));
    }

    @Test
    void expiredGoogleLoginCannotBeFinished() throws Exception {
        String login = googleLogin("g-1", "late@example.com", Map.of());
        jdbc.update("UPDATE google_login SET expires_at = clock_timestamp() - interval '1 second'");
        assertEquals(401, finish(login, "{\"role\":{\"role\":\"CUSTOMER\"}}").status());
    }

    private record GoogleStart(String cookie, Map<String, String> query) {}

    private GoogleStart startGoogle() {
        HttpResponse<String> start = send(HttpRequest.newBuilder(uri("/api/auth/google/start")));
        assertEquals(302, start.statusCode());
        String setCookie = start.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(setCookie.contains("HttpOnly") && setCookie.contains("Secure") && setCookie.contains("SameSite=Lax"), setCookie);
        URI google = URI.create(start.headers().firstValue("Location").orElseThrow());
        assertEquals("accounts.google.com", google.getHost());
        Map<String, String> query = Arrays.stream(google.getRawQuery().split("&")).map(p -> p.split("=", 2))
                .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
        assertEquals("openid email profile", query.get("scope"));
        return new GoogleStart(setCookie.split(";")[0], query);
    }

    /** Goes through the whole redirect round trip. Returns the login cookie's value, or null if it was refused. */
    private String googleLogin(String subject, String email, Map<String, Object> overrides) throws Exception {
        GoogleStart start = startGoogle();
        Map<String, Object> claims = new HashMap<>(Map.of("iss", "https://accounts.google.com", "aud", "client-1",
                "sub", subject, "email", email, "email_verified", true, "name", "Google Name",
                "nonce", start.query().get("nonce"), "exp", Instant.now().getEpochSecond() + 300));
        claims.putAll(overrides);
        googleClaims = claims;
        HttpResponse<String> back = send(HttpRequest.newBuilder(
                uri("/api/auth/google/callback?code=4%2Fabc&state=" + start.query().get("state"))).header("Cookie", start.cookie()));
        assertEquals("4/abc", googleRequest.get("code"));
        assertEquals(start.query().get("code_challenge"), Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(googleRequest.get("code_verifier").getBytes(StandardCharsets.US_ASCII))));
        String location = back.headers().firstValue("Location").orElseThrow();
        if (location.equals("https://tomato.example/login?google=failed")) {
            return null;
        }
        assertEquals("https://tomato.example/login/google", location);
        return back.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("tomato_google_login="))
                .peek(c -> assertTrue(c.contains("SameSite=Strict") && c.contains("HttpOnly"), c))
                .map(c -> c.split(";")[0].split("=", 2)[1]).findFirst().orElseThrow();
    }

    private Reply finish(String login, String body) {
        return reply(HttpRequest.newBuilder(uri("/api/auth/google/finish")).header("Cookie", "tomato_google_login=" + login)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    // ---------- Helpers

    private Reply signUp(String name, String email, String role, String extra) {
        return post("/api/auth/signup", null, "{\"name\":\"%s\",\"email\":\"%s\",\"password\":\"%s\",\"role\":\"%s\"%s}"
                .formatted(name, email, PASSWORD, role, extra));
    }

    private Reply logIn(String login, String password) {
        return post("/api/auth/login", null, "{\"login\":\"%s\",\"password\":\"%s\"}".formatted(login, password));
    }

    private Reply changePassword(String token, String current, String next) {
        return post("/api/auth/me/password", token, "{\"current_password\":\"%s\",\"new_password\":\"%s\"}".formatted(current, next));
    }

    private String admin() {
        return logIn("demo-admin", "admin-test-password").token();
    }

    private Reply decide(String id, boolean approve, String reason) {
        return post("/api/admin/applications/" + id + "/decision", admin(),
                "{\"approve\":" + approve + (reason != null ? ",\"reason\":\"" + reason + "\"" : "") + "}");
    }

    private String roleStatus(String token) {
        return get("/api/auth/me", token).body().path("roles").get(0).path("status").asString();
    }

    private static String claim(String token, String name) {
        return JSON.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1])).path(name).asString();
    }

    private int count(String table) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class));
    }

    private Reply get(String path, String token) {
        return reply(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token));
    }

    private Reply post(String path, String token, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return reply(request);
    }

    private Reply reply(HttpRequest.Builder request) {
        HttpResponse<String> response = send(request);
        return new Reply(response.statusCode(), response.body().isEmpty() ? JSON.nullNode() : JSON.readTree(response.body()), response);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
