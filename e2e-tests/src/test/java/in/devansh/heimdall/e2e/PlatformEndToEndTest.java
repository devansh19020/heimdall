package in.devansh.heimdall.e2e;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static in.devansh.heimdall.e2e.Platform.ANALYTICS;
import static in.devansh.heimdall.e2e.Platform.GATEWAY;
import static in.devansh.heimdall.e2e.Platform.MANAGEMENT;
import static in.devansh.heimdall.e2e.Platform.url;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * One tenant's whole journey through the real images: the platform admin creates an
 * organization and its admin; the tenant creates a route and an API key; the change reaches
 * the gateway over Kafka; a request is proxied to the backend; its access event reaches
 * analytics over Kafka and shows up in the tenant's analytics, verified with management's
 * published RS256 key. Along the way: metrics and JSON logs carry the same request.
 */
@Testcontainers(disabledWithoutDocker = true)
class PlatformEndToEndTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static final String SLUG = "acme";
    private static final String TENANT_ADMIN = "acme-admin";
    private static final String TENANT_PASSWORD = "acme-admin-password";
    private static final String CORRELATION_ID = "e2e-journey-000001";

    @BeforeAll
    static void startPlatform() {
        Platform.start();
    }

    @Test
    void routeCreatedInManagementIsProxiedByTheGatewayAndCountedInAnalytics() throws Exception {
        String management = url(MANAGEMENT, 8081);
        String gateway = url(GATEWAY, 8080);
        String analytics = url(ANALYTICS, 8082);

        // 1. Platform admin: organization and its tenant admin.
        String platformToken = login(management, "platform-admin", Platform.PLATFORM_ADMIN_PASSWORD);
        JsonNode organization = send("POST", management + "/api/platform/organizations", platformToken,
                Map.of("name", "Acme Corp", "slug", SLUG), 201);
        long organizationId = organization.get("id").asLong();
        send("POST", management + "/api/platform/organizations/" + organizationId + "/tenant-admin", platformToken,
                Map.of("username", TENANT_ADMIN, "password", TENANT_PASSWORD, "enabled", true), 201);
        // New organizations start PENDING; their admins can sign in once it's activated.
        send("PATCH", management + "/api/platform/organizations/" + organizationId + "/status", platformToken,
                Map.of("status", "ACTIVE"), 200);

        // 2. Tenant admin: an API-key route to the echo backend, and a key for it.
        String tenantToken = login(management, TENANT_ADMIN, TENANT_PASSWORD);
        Map<String, Object> route = new LinkedHashMap<String, Object>();
        route.put("routeId", "echo");
        route.put("name", "Echo");
        route.put("pathPattern", "/" + SLUG + "/echo/**");
        route.put("targetBaseUrl", "http://target:8080");
        route.put("targetPathPrefix", "/v1");
        route.put("responseTimeoutMs", 5000);
        route.put("active", true);
        route.put("allowedMethods", List.of("GET"));
        route.put("headerRules", List.of(Map.of("direction", "REQUEST", "action", "ADD",
                "headerName", "X-Upstream-Token", "headerValue", "upstream-secret")));
        route.put("authMode", "API_KEY");
        route.put("requiredScopes", List.of("echo:read"));
        send("POST", management + "/api/tenant/routes", tenantToken, route, 201);
        String apiKey = send("POST", management + "/api/tenant/api-keys", tenantToken,
                Map.of("name", "e2e", "scopes", List.of("echo:read")), 201).get("key").asString();

        // 3. The gateway learns about the route and key from Kafka (its periodic reload is a
        // minute away, so arriving within 30 s means the event did it) and proxies.
        AtomicReference<HttpResponse<String>> proxied = new AtomicReference<HttpResponse<String>>();
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).until(() -> {
            HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(gateway + "/" + SLUG + "/echo/hello?x=1"))
                    .header("X-API-Key", apiKey)
                    .header("X-Correlation-ID", CORRELATION_ID)
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            proxied.set(response);
            return response.statusCode() == 200;
        });
        JsonNode echoed = JSON.readTree(proxied.get().body());
        assertThat(echoed.get("path").asString()).isEqualTo("/v1/hello");
        assertThat(echoed.get("headers").get("x-correlation-id").asString()).isEqualTo(CORRELATION_ID);
        assertThat(echoed.get("headers").get("x-upstream-token").asString()).isEqualTo("upstream-secret");
        assertThat(echoed.get("headers").has("x-api-key")).isFalse();
        assertThat(proxied.get().headers().firstValue("X-Correlation-ID")).hasValue(CORRELATION_ID);

        HttpResponse<String> withoutKey = HTTP.send(HttpRequest.newBuilder(URI.create(gateway + "/" + SLUG + "/echo/hello"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(withoutKey.statusCode()).isEqualTo(401);

        // 4. The access event reaches analytics through Kafka; the tenant's token (RS256, checked
        // against management's JWKS) reads it back by correlation ID, without the query string.
        AtomicReference<JsonNode> events = new AtomicReference<JsonNode>();
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofSeconds(1)).until(() -> {
            events.set(send("GET", analytics + "/api/analytics/events?correlationId=" + CORRELATION_ID,
                    tenantToken, null, 200));
            return events.get().size() > 0;
        });
        JsonNode event = events.get().get(0);
        assertThat(event.get("organizationId").asLong()).isEqualTo(organizationId);
        assertThat(event.get("routeId").asString()).isEqualTo("echo");
        assertThat(event.get("status").asInt()).isEqualTo(200);
        assertThat(event.get("outcome").asString()).isEqualTo("FORWARDED");
        assertThat(event.get("path").asString()).isEqualTo("/" + SLUG + "/echo/hello");

        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).until(() ->
                send("GET", analytics + "/api/analytics/summary", tenantToken, null, 200)
                        .get("totalRequests").asLong() >= 2);

        // The gateway's own token never carries the analytics audience.
        String gatewayToken = login(management, "gateway-service", Platform.GATEWAY_PASSWORD);
        send("GET", analytics + "/api/analytics/summary", gatewayToken, null, 401);

        // 5. Tokens name the key that signed them, and management publishes it.
        String kid = JSON.readTree(Base64.getUrlDecoder().decode(tenantToken.split("\\.")[0])).get("kid").asString();
        JsonNode jwks = send("GET", management + "/.well-known/jwks.json", null, null, 200);
        assertThat(jwks.get("keys").get(0).get("kid").asString()).isEqualTo(kid);
        assertThat(jwks.get("keys").get(0).has("d")).isFalse();

        // 6. Metrics on the private ports, tagged by route rather than by URL.
        String gatewayMetrics = text(url(GATEWAY, 9080) + "/actuator/prometheus");
        assertThat(gatewayMetrics).containsPattern(
                "heimdall_gateway_requests_seconds_count\\{[^}]*outcome=\"FORWARDED\"[^}]*route=\"echo\"[^}]*\\} [1-9]");
        assertThat(gatewayMetrics).contains("heimdall_gateway_upstream_seconds_count{");
        assertThat(gatewayMetrics).containsPattern("heimdall_gateway_routes(\\{[^}]*\\})? 1\\.0");
        assertThat(text(url(MANAGEMENT, 9081) + "/actuator/prometheus"))
                .containsPattern("heimdall_management_logins_total\\{[^}]*outcome=\"success\"[^}]*\\}");
        assertThat(text(url(ANALYTICS, 9082) + "/actuator/prometheus"))
                .containsPattern("heimdall_analytics_events_stored_total(\\{[^}]*\\})? [1-9]");

        // 7. JSON logs: the gateway's access line carries the correlation ID as a field.
        String accessLine = GATEWAY.getLogs().lines()
                .filter(line -> line.contains("gateway.access") && line.contains(CORRELATION_ID))
                .findFirst().orElseThrow();
        JsonNode logged = JSON.readTree(accessLine);
        assertThat(logged.get("correlationId").asString()).isEqualTo(CORRELATION_ID);
        assertThat(logged.get("message").asString()).contains("outcome=FORWARDED");
    }

    private static String login(String management, String username, String password) throws Exception {
        return send("POST", management + "/api/auth/login", null,
                Map.of("username", username, "password", password), 200).get("token").asString();
    }

    private static JsonNode send(String method, String url, String token, Object body, int expectedStatus)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if(body != null) {
            request.header("Content-Type", "application/json");
        }
        if(token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).as(method + " " + url + " -> " + response.body()).isEqualTo(expectedStatus);
        return response.body().isEmpty() ? JSON.nullNode() : JSON.readTree(response.body());
    }

    private static String text(String url) throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(url).isEqualTo(200);
        return response.body();
    }
}
