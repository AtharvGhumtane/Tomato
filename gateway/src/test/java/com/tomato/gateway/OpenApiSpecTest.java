package com.tomato.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiSpecTest {

    @LocalServerPort
    private int port;

    @Autowired
    private RouteDefinitionLocator routes;

    @Test
    void specDescribesEveryRoute() {
        byte[] body = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build()
                .get().uri("/v3/api-docs").exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith("application/json")
                .expectBody().returnResult().getResponseBody();
        JsonNode spec = new ObjectMapper().readTree(body);

        List<RouteDefinition> definitions = routes.getRouteDefinitions().collectList().block();
        assertNotNull(definitions);
        assertFalse(definitions.isEmpty());
        for (RouteDefinition route : definitions) {
            String path = predicate(route, "Path");
            String method = predicate(route, "Method").toLowerCase();
            JsonNode operation = spec.path("paths").path(path).path(method);
            assertFalse(operation.isMissingNode(), "Undocumented route: " + method + " " + path);
            assertFalse(operation.path("responses").isEmpty(), "No responses documented: " + path);

            Matcher variable = Pattern.compile("\\{(\\w+)}").matcher(path);
            while (variable.find()) {
                assertTrue(operation.path("parameters").toString().contains("\"name\":\"" + variable.group(1) + "\""),
                        "Undocumented path parameter " + variable.group() + " in " + path);
            }
        }
        int operations = 0;
        for (JsonNode path : spec.path("paths")) {
            operations += path.size();
        }
        assertEquals(definitions.size(), operations, "Spec documents a path the gateway does not route");

        Matcher ref = Pattern.compile("#/components/schemas/(\\w+)").matcher(spec.toString());
        while (ref.find()) {
            assertTrue(spec.path("components").path("schemas").has(ref.group(1)), "Dangling schema: " + ref.group(1));
        }
    }

    private static String predicate(RouteDefinition route, String name) {
        return route.getPredicates().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow()
                .getArgs().values().iterator().next();
    }
}
