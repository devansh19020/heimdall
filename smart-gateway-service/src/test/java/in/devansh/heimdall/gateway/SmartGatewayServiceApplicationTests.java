package in.devansh.heimdall.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import in.devansh.heimdall.gateway.client.ManagementApiClient;
import in.devansh.heimdall.gateway.dto.GatewayApiKey;
import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.dto.HeaderRule;
import in.devansh.heimdall.gateway.service.GatewayConfigurationLoader;
import in.devansh.heimdall.gateway.support.TestTarget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End to end through the running gateway: servlet filters, Spring Security, real Redis and
 * Kafka, and a real HTTP target. Only API Management is mocked.
 */
@SpringBootTest(properties = {
        "GATEKEEPER_GATEWAY_PASSWORD=test-gateway-service-password",
        "GATEKEEPER_REDIS_PASSWORD=",
        "gateway.config.refresh-interval-ms=3600000",
        "gateway.proxy.max-request-bytes=1024",
        // Tests turn metrics export off by default; this test scrapes the Prometheus registry.
        "management.prometheus.metrics.export.enabled=true"
})
@AutoConfigureMockMvc
@Import(SmartGatewayServiceApplicationTests.Containers.class)
@Testcontainers(disabledWithoutDocker = true)
class SmartGatewayServiceApplicationTests {

    private static final String CORRELATION_ID = "test-correlation-0001";
    private static final String ACME_KEY = "hk_AcmeReports1_" + "a".repeat(40);
    private static final String ACME_KEY_WITHOUT_SCOPE = "hk_AcmeNoScope1_" + "b".repeat(40);
    private static final String OTHER_TENANT_KEY = "hk_OtherTenant1_" + "c".repeat(40);

    private static final TestTarget TARGET = startTarget();
    private static final int CLOSED_PORT = closedPort();

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {

        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redisContainer() {
            return new GenericContainer<>(DockerImageName.parse("redis:8-alpine")).withExposedPorts(6379);
        }

        @Bean
        @ServiceConnection
        KafkaContainer kafkaContainer() {
            return new KafkaContainer(DockerImageName.parse("apache/kafka:4.4.0"));
        }
    }

    @DynamicPropertySource
    static void targets(DynamicPropertyRegistry registry) {
        // The test target listens on loopback, so it has to be allow-listed like a dev target.
        registry.add("gateway.proxy.allowed-hosts",
                () -> "127.0.0.1:" + TARGET.port() + ",127.0.0.1:" + CLOSED_PORT);
    }

    @MockitoBean
    private ManagementApiClient managementApiClient;

    @Autowired
    private GatewayConfigurationLoader configurationLoader;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @BeforeEach
    void routes() {
        String target = TARGET.baseUrl();

        GatewayRoute orders = route("orders", "/acme/orders/**", target, "/v1", null, 2000, "GET", "POST");
        orders.setHeaderRules(Arrays.asList(
                rule("REQUEST", "ADD", "X-Tenant", "acme"),
                rule("REQUEST", "REMOVE", "X-Remove-Me", null),
                rule("RESPONSE", "REMOVE", "X-Upstream-Secret", null),
                rule("RESPONSE", "ADD", "X-Gateway-Route", "orders")));

        GatewayRoute secured = route("secured", "/acme/reports/**", target, "/reports", null, 2000, "GET");
        secured.setAuthMode("API_KEY");
        secured.setRequiredScopes(new HashSet<String>(Arrays.asList("reports:read")));

        GatewayRoute payments = route("payments", "/acme/payments/**", target, "/payments", null, 2000, "POST");
        payments.setIdempotencyEnabled(true);

        List<GatewayRoute> routes = Arrays.asList(
                orders,
                route("slow", "/acme/slow/**", target, "/slow", null, 300, "GET"),
                route("errors", "/acme/errors/**", target, "/status", null, 2000, "GET"),
                route("redirect", "/acme/redirect", target, "/redirect", null, 2000, "GET"),
                route("limited", "/acme/limited/**", target, "/", 2, 2000, "GET"),
                route("down", "/acme/down/**", "http://127.0.0.1:" + CLOSED_PORT, "/", null, 2000, "GET"),
                route("blocked", "/acme/blocked/**", "http://127.0.0.1:1", "/", null, 2000, "GET"),
                secured,
                payments);

        when(managementApiClient.fetchActiveRoutes()).thenReturn(routes);
        when(managementApiClient.fetchActiveApiKeys()).thenReturn(Arrays.asList(
                apiKey(ACME_KEY, 1L, "reports:read"),
                apiKey(ACME_KEY_WITHOUT_SCOPE, 1L),
                apiKey(OTHER_TENANT_KEY, 2L, "reports:read")));
        configurationLoader.refresh();
    }

    @AfterAll
    static void stopTarget() {
        TARGET.close();
    }

    @Test
    void forwardsWithPathRewriteHeaderRulesAndCorrelationId() throws Exception {
        mockMvc.perform(get("/acme/orders/42?expand=items")
                        .header("X-Correlation-ID", CORRELATION_ID)
                        .header("X-API-Key", "gateway-credential")
                        .header("X-Remove-Me", "client-secret")
                        .header("Authorization", "Bearer end-user-token"))
                .andExpect(status().isOk())
                // what the target received
                .andExpect(jsonPath("$.path").value("/v1/42"))
                .andExpect(jsonPath("$.query").value("expand=items"))
                .andExpect(jsonPath("$.headers['x-tenant']").value("acme"))
                .andExpect(jsonPath("$.headers['authorization']").value("Bearer end-user-token"))
                .andExpect(jsonPath("$.headers['x-correlation-id']").value(CORRELATION_ID))
                .andExpect(jsonPath("$.headers['x-forwarded-for']").value("127.0.0.1"))
                .andExpect(jsonPath("$.headers['x-remove-me']").doesNotExist())
                .andExpect(jsonPath("$.headers['x-api-key']").doesNotExist())
                // what the client received
                .andExpect(header().stringValues("X-Correlation-ID", CORRELATION_ID))
                .andExpect(header().string("X-Gateway-Route", "orders"))
                .andExpect(header().doesNotExist("X-Upstream-Secret"));
    }

    @Test
    void requestBodiesPassThroughUntouched() throws Exception {
        mockMvc.perform(post("/acme/orders")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("a=1&b=two"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.method").value("POST"))
                .andExpect(jsonPath("$.body").value("a=1&b=two"));

        mockMvc.perform(post("/acme/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"item\":\"book\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("{\"item\":\"book\"}"));
    }

    @Test
    void targetErrorsAndRedirectsAreRelayedAsIs() throws Exception {
        mockMvc.perform(get("/acme/errors/500"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string("target exploded"));

        mockMvc.perform(get("/acme/redirect"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "http://example.org/"));
    }

    @Test
    void slowTargetTimesOutWith504() throws Exception {
        long startedAt = System.nanoTime();

        mockMvc.perform(get("/acme/slow/report"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.message").value("The target did not respond in time"));

        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)).isLessThan(1500);
    }

    @Test
    void unreachableAndBlockedTargetsAre502() throws Exception {
        mockMvc.perform(get("/acme/down/x"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("The target could not be reached"));

        mockMvc.perform(get("/acme/blocked/x"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("The route's target address is not allowed"));
    }

    @Test
    void malformedAndOversizedRequestsAreRejected() throws Exception {
        mockMvc.perform(get(URI.create("/acme/orders/%2e%2e/admin")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/acme/orders")
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(new byte[2048]))
                .andExpect(status().isContentTooLarge());

        mockMvc.perform(get("/nobody/here"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("X-Correlation-ID", not(containsString(" "))));
    }

    @Test
    void requestsAreMeasuredByOutcomeAndRouteWithBoundedTags() throws Exception {
        mockMvc.perform(get("/acme/orders/metrics-1")).andExpect(status().isOk());
        mockMvc.perform(get("/nobody/random-" + System.nanoTime())).andExpect(status().isNotFound());

        Timer forwarded = meterRegistry.find("heimdall.gateway.requests")
                .tags("outcome", "FORWARDED", "route", "orders", "status", "2xx").timer();
        assertThat(forwarded).isNotNull();
        assertThat(forwarded.count()).isGreaterThanOrEqualTo(1);
        assertThat(meterRegistry.find("heimdall.gateway.upstream").tags("route", "orders").timer()).isNotNull();

        // Unmatched traffic shares one series: the URL never becomes a tag.
        Timer unmatched = meterRegistry.find("heimdall.gateway.requests")
                .tags("outcome", "ROUTE_NOT_FOUND", "route", "none", "organization", "none").timer();
        assertThat(unmatched).isNotNull();
        assertThat(meterRegistry.find("heimdall.gateway.routes").gauge().value()).isGreaterThan(0);

        String scrape = ((PrometheusMeterRegistry) meterRegistry).scrape();
        assertThat(scrape).contains("heimdall_gateway_requests_seconds_bucket")
                .contains("heimdall_gateway_access_events_dropped_total")
                .contains("heimdall_gateway_config_age_seconds")
                .doesNotContain("random-");
    }

    @Test
    void rateLimitIsEnforcedThroughRedis() throws Exception {
        mockMvc.perform(get("/acme/limited/a"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Remaining", "1"));

        mockMvc.perform(get("/acme/limited/a"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Remaining", "0"));

        mockMvc.perform(get("/acme/limited/a"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void apiKeyRoutesNeedAnActiveKeyOfTheTenantWithTheRequiredScope() throws Exception {
        mockMvc.perform(get("/acme/reports/daily"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "ApiKey header=\"X-API-Key\""));

        mockMvc.perform(get("/acme/reports/daily").header("X-API-Key", "hk_AcmeReports1_" + "z".repeat(40)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/acme/reports/daily").header("X-API-Key", OTHER_TENANT_KEY))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/acme/reports/daily").header("X-API-Key", ACME_KEY_WITHOUT_SCOPE))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/acme/reports/daily").header("X-API-Key", ACME_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.path").value("/reports/daily"))
                .andExpect(jsonPath("$.headers['x-api-key']").doesNotExist());
    }

    @Test
    void retriedPostIsReplayedAndReachesTheTargetOnlyOnce() throws Exception {
        String idempotencyKey = UUID.randomUUID().toString();

        String first = mockMvc.perform(post("/acme/payments/charge")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500}"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.headers['idempotency-key']").value(idempotencyKey))
                .andReturn().getResponse().getContentAsString();

        String replayed = mockMvc.perform(post("/acme/payments/charge")
                        .header("Idempotency-Key", idempotencyKey)
                        .header("X-Correlation-ID", "retry-correlation-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(header().stringValues("X-Correlation-ID", "retry-correlation-01"))
                .andReturn().getResponse().getContentAsString();

        assertThat(replayed).isEqualTo(first);
        assertThat(TARGET.requestCount("/payments/charge")).isEqualTo(1);

        mockMvc.perform(post("/acme/payments/charge")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":900}"))
                .andExpect(status().isUnprocessableContent());

        mockMvc.perform(post("/acme/payments/charge")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This route requires an Idempotency-Key header on POST requests"));

        assertThat(TARGET.requestCount("/payments/charge")).isEqualTo(1);
    }

    @Test
    void matchedRequestsArePublishedAsAccessEventsWithoutTheQueryString() throws Exception {
        mockMvc.perform(get("/acme/orders/77?token=secret").header("X-Correlation-ID", "access-event-test-01")
                        .header("X-API-Key", "ignored-on-open-routes"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/nobody/here").header("X-Correlation-ID", "access-event-unmatched"))
                .andExpect(status().isNotFound());

        try(Consumer<String, String> consumer = consumerFactory.createConsumer("access-test-" + UUID.randomUUID(), null)) {
            consumer.subscribe(Collections.singletonList("gateway-access-events"));

            ConsumerRecord<String, String> found = null;
            long deadline = System.currentTimeMillis() + 15000;
            while(found == null && System.currentTimeMillis() < deadline) {
                for(ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    Header header = record.headers().lastHeader("X-Correlation-ID");
                    String correlation = header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
                    assertThat(correlation).isNotEqualTo("access-event-unmatched");
                    if("access-event-test-01".equals(correlation)) {
                        found = record;
                    }
                }
            }

            assertThat(found).as("access event on the topic").isNotNull();
            assertThat(found.key()).isEqualTo("1");
            assertThat(found.value()).contains("\"routeId\":\"orders\"", "\"path\":\"/acme/orders/77\"",
                    "\"status\":200", "\"outcome\":\"FORWARDED\"").doesNotContain("secret");
        }
    }

    @Test
    void configurationEventTriggersReload() throws Exception {
        Mockito.clearInvocations(managementApiClient);

        // The listener starts from the latest offset, so keep publishing until its partition
        // assignment has completed and an event gets through.
        boolean reloaded = false;
        for(int attempt = 0; attempt < 30 && !reloaded; attempt++) {
            kafkaTemplate.send("gateway-configuration-events", "1:orders",
                    "{\"eventType\":\"GATEWAY_CONFIGURATION_CHANGED\"}").get(10, TimeUnit.SECONDS);
            Thread.sleep(500);

            reloaded = Mockito.mockingDetails(managementApiClient).getInvocations().stream()
                    .anyMatch(invocation -> invocation.getMethod().getName().equals("fetchActiveRoutes"));
        }

        assertThat(reloaded).as("a configuration event reloads routes from API Management").isTrue();
    }

    private static GatewayRoute route(String routeId, String pattern, String baseUrl, String prefix,
                                      Integer requestsPerMinute, int timeoutMs, String... methods) {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId(routeId);
        route.setPathPattern(pattern);
        route.setTargetBaseUrl(baseUrl);
        route.setTargetPathPrefix(prefix);
        route.setRequestsPerMinute(requestsPerMinute);
        route.setResponseTimeoutMs(timeoutMs);
        route.setAllowedMethods(new HashSet<String>(Arrays.asList(methods)));
        return route;
    }

    private static GatewayApiKey apiKey(String key, Long organizationId, String... scopes) {
        GatewayApiKey apiKey = new GatewayApiKey();
        apiKey.setOrganizationId(organizationId);
        apiKey.setKeyPrefix(key.substring(3, 15));
        apiKey.setKeyHash(sha256Hex(key));
        apiKey.setScopes(new HashSet<String>(Arrays.asList(scopes)));
        return apiKey;
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch(NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static HeaderRule rule(String direction, String action, String name, String value) {
        HeaderRule rule = new HeaderRule();
        rule.setDirection(direction);
        rule.setAction(action);
        rule.setHeaderName(name);
        rule.setHeaderValue(value);
        return rule;
    }

    private static TestTarget startTarget() {
        try {
            return new TestTarget();
        }
        catch(IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static int closedPort() {
        try {
            return TestTarget.closedPort();
        }
        catch(IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
