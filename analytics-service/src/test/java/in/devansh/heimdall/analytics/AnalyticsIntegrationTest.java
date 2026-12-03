package in.devansh.heimdall.analytics;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.SecurityContext;
import com.sun.net.httpserver.HttpServer;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.io.IOException;
import java.net.InetSocketAddress;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import in.devansh.heimdall.analytics.document.AccessEventDocument;
import in.devansh.heimdall.analytics.event.AccessEventConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real Kafka and MongoDB (mongo:7, as in compose): events go in through the topic, in the
 * gateway's JSON shape, and come out through the API under the caller's tenant scope.
 */
@SpringBootTest(properties = {
        // Replaced by the container's service connection; only has to resolve.
        "GATEKEEPER_MONGO_URI=mongodb://localhost:1/unused"
})
@AutoConfigureMockMvc
@Import(AnalyticsIntegrationTest.Containers.class)
@Testcontainers(disabledWithoutDocker = true)
class AnalyticsIntegrationTest {

    /** Stands in for management: signs test tokens, and its public key is served as a JWKS. */
    private static final RSAKey SIGNING_KEY = generateKey();
    private static final HttpServer JWKS_SERVER = serveJwks();

    @DynamicPropertySource
    static void jwks(DynamicPropertyRegistry registry) {
        registry.add("security.jwt.jwk-set-uri",
                () -> "http://localhost:" + JWKS_SERVER.getAddress().getPort() + "/.well-known/jwks.json");
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test-key").algorithm(JWSAlgorithm.RS256).generate();
        }
        catch(JOSEException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static HttpServer serveJwks() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            byte[] body = new JWKSet(SIGNING_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server.createContext("/.well-known/jwks.json", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        }
        catch(IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Start of the hour two hours ago: every event falls in the two hours after it. */
    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(2, ChronoUnit.HOURS);

    private static boolean seeded;

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {

        @Bean
        @ServiceConnection
        MongoDBContainer mongoContainer() {
            return new MongoDBContainer(DockerImageName.parse("mongo:7"));
        }

        @Bean
        @ServiceConnection
        KafkaContainer kafkaContainer() {
            return new KafkaContainer(DockerImageName.parse("apache/kafka:4.4.0"));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void seed() throws Exception {
        if(seeded) {
            return;
        }

        List<String> events = new ArrayList<String>();
        // Organization 1, first hour: route orders.
        events.add(event("o1", 1, "orders", 5, 200, "FORWARDED", 10, "trace-me-0001"));
        events.add(event("o2", 1, "orders", 10, 200, "FORWARDED", 20, null));
        events.add(event("o3", 1, "orders", 15, 200, "FORWARDED", 30, null));
        events.add(event("o4", 1, "orders", 20, 200, "FORWARDED", 40, null));
        events.add(event("o5", 1, "orders", 25, 500, "FORWARDED", 100, null));
        events.add(event("o6", 1, "orders", 30, 429, "RATE_LIMITED", 1, null));
        // Organization 1, second hour: route payments.
        events.add(event("p1", 1, "payments", 70, 201, "FORWARDED", 50, null));
        events.add(event("p2", 1, "payments", 75, 201, "IDEMPOTENT_REPLAY", 2, null));
        // Organization 2.
        events.add(event("r1", 2, "reports", 5, 200, "FORWARDED", 5, null));
        events.add(event("r2", 2, "reports", 6, 200, "FORWARDED", 5, null));
        events.add(event("r3", 2, "reports", 7, 200, "FORWARDED", 5, null));
        // Redelivered: must be stored once.
        events.add(event("o1", 1, "orders", 5, 200, "FORWARDED", 10, "trace-me-0001"));

        for(String event : events) {
            kafkaTemplate.send("gateway-access-events", "k", event).get(10, TimeUnit.SECONDS);
        }
        // Unusable records go to the dead-letter topic.
        kafkaTemplate.send("gateway-access-events", "k", "not json at all").get(10, TimeUnit.SECONDS);
        kafkaTemplate.send("gateway-access-events", "k",
                event("bad", 1, "orders", 5, 200, "FORWARDED", 1, null).replace("\"organizationId\":1,", ""))
                .get(10, TimeUnit.SECONDS);

        long deadline = System.currentTimeMillis() + 30000;
        while(mongoTemplate.count(new Query(), AccessEventDocument.class) < 11
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(200);
        }
        assertThat(mongoTemplate.count(new Query(),
                AccessEventDocument.class)).isEqualTo(11);
        seeded = true;
    }

    @Test
    void tenantSummaryCoversOnlyItsOwnOrganization() throws Exception {
        mockMvc.perform(get("/api/analytics/summary").param("from", BASE.toString())
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(1))
                .andExpect(jsonPath("$.totalRequests").value(8))
                .andExpect(jsonPath("$.forwarded").value(6))
                .andExpect(jsonPath("$.clientErrors").value(1))
                .andExpect(jsonPath("$.serverErrors").value(1))
                .andExpect(jsonPath("$.rateLimited").value(1))
                .andExpect(jsonPath("$.idempotentReplays").value(1))
                .andExpect(jsonPath("$.errorRate").value(0.25))
                .andExpect(jsonPath("$.maxLatencyMs").value(100))
                .andExpect(jsonPath("$.p95LatencyMs").isNumber());

        mockMvc.perform(get("/api/analytics/summary").param("organizationId", "2")
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(status().isForbidden());
    }

    @Test
    void platformAdminSeesEveryOrganizationOrPicksOne() throws Exception {
        mockMvc.perform(get("/api/analytics/summary").param("from", BASE.toString())
                        .header("Authorization", bearer("PLATFORM_ADMIN", null)))
                .andExpect(jsonPath("$.totalRequests").value(11))
                .andExpect(jsonPath("$.organizationId").doesNotExist());

        mockMvc.perform(get("/api/analytics/summary").param("from", BASE.toString()).param("organizationId", "2")
                        .header("Authorization", bearer("PLATFORM_ADMIN", null)))
                .andExpect(jsonPath("$.totalRequests").value(3));

        mockMvc.perform(get("/api/analytics/routes").param("from", BASE.toString())
                        .header("Authorization", bearer("PLATFORM_ADMIN", null)))
                .andExpect(jsonPath("$[*].routeId").value(contains("orders", "reports", "payments")));
    }

    @Test
    void timeseriesHasEveryBucketInTheRange() throws Exception {
        mockMvc.perform(get("/api/analytics/timeseries")
                        .param("from", BASE.toString()).param("to", BASE.plus(2, ChronoUnit.HOURS).toString())
                        .param("interval", "HOUR")
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points", hasSize(2)))
                .andExpect(jsonPath("$.points[0].bucketStart").value(BASE.toString()))
                .andExpect(jsonPath("$.points[0].requests").value(6))
                .andExpect(jsonPath("$.points[0].errors").value(2))
                .andExpect(jsonPath("$.points[1].requests").value(2));

        // Five-minute buckets over the same range: 24 of them, mostly empty.
        mockMvc.perform(get("/api/analytics/timeseries")
                        .param("from", BASE.toString()).param("to", BASE.plus(2, ChronoUnit.HOURS).toString())
                        .param("interval", "FIVE_MINUTES")
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(jsonPath("$.points", hasSize(24)))
                .andExpect(jsonPath("$.points[1].requests").value(1))
                .andExpect(jsonPath("$.points[0].requests").value(0))
                .andExpect(jsonPath("$.points[0].avgLatencyMs").doesNotExist());
    }

    @Test
    void routesAndOutcomesBreakDownTheTenantsTraffic() throws Exception {
        mockMvc.perform(get("/api/analytics/routes").param("from", BASE.toString())
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].routeId").value("orders"))
                .andExpect(jsonPath("$[0].requests").value(6))
                .andExpect(jsonPath("$[0].errors").value(2))
                .andExpect(jsonPath("$[1].routeId").value("payments"));

        mockMvc.perform(get("/api/analytics/outcomes").param("from", BASE.toString())
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(jsonPath("$[0].outcome").value("FORWARDED"))
                .andExpect(jsonPath("$[0].status").value(200))
                .andExpect(jsonPath("$[0].count").value(4));
    }

    @Test
    void requestsCanBeTracedByCorrelationIdWithinTheTenant() throws Exception {
        mockMvc.perform(get("/api/analytics/events").param("correlationId", "trace-me-0001")
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].eventId").value("o1"))
                .andExpect(jsonPath("$[0].path").value("/acme/orders/1"));

        mockMvc.perform(get("/api/analytics/events").param("correlationId", "trace-me-0001")
                        .header("Authorization", bearer("TENANT_ADMIN", 2L)))
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/analytics/events").param("from", BASE.toString()).param("limit", "3")
                        .header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].eventId").value("p2"));
    }

    @Test
    void unusableEventsAreDeadLettered() {
        List<String> reasons = new ArrayList<String>();
        try(Consumer<String, String> consumer = consumerFactory.createConsumer("dlt-" + UUID.randomUUID(), null)) {
            consumer.subscribe(Collections.singletonList("gateway-access-events.DLT"));
            long deadline = System.currentTimeMillis() + 15000;
            while(reasons.size() < 2 && System.currentTimeMillis() < deadline) {
                for(ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    reasons.add(new String(record.headers().lastHeader(AccessEventConsumer.REASON_HEADER).value(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        assertThat(reasons).hasSize(2);
        assertThat(reasons).anyMatch(reason -> reason.startsWith("not a readable access event"));
        assertThat(reasons).anyMatch(reason -> reason.contains("organizationId"));
    }

    @Test
    void badParametersAre400() throws Exception {
        String tenant = bearer("TENANT_ADMIN", 1L);

        mockMvc.perform(get("/api/analytics/summary").param("from", "2026-01-02T00:00:00Z")
                .param("to", "2026-01-01T00:00:00Z").header("Authorization", tenant)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/analytics/summary").param("from", "2025-01-01T00:00:00Z")
                .param("to", "2026-01-01T00:00:00Z").header("Authorization", tenant)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/analytics/timeseries").param("from", BASE.minus(30, ChronoUnit.DAYS).toString())
                .param("interval", "MINUTE").header("Authorization", tenant)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/analytics/timeseries").param("interval", "WEEK")
                .header("Authorization", tenant)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/analytics/events").param("limit", "0")
                .header("Authorization", tenant)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/analytics/summary").param("from", "yesterday")
                .header("Authorization", tenant)).andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminTokensWithTheAnalyticsAudienceAreAccepted() throws Exception {
        mockMvc.perform(get("/api/analytics/summary")).andExpect(status().isUnauthorized());

        // A management-only token (what the gateway's service account gets) is refused.
        mockMvc.perform(get("/api/analytics/summary")
                        .header("Authorization", token("TENANT_ADMIN", 1L, Collections.singletonList("heimdall-management"))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/analytics/summary").header("Authorization", bearer("GATEWAY_SERVICE", null)))
                .andExpect(status().isForbidden());

        // Signed by a key management never published.
        RSAKey stranger = generateKey();
        Instant now = Instant.now();
        String forged = sign(stranger, JwtClaimsSet.builder().issuer("heimdall-api-management")
                .audience(Arrays.asList("heimdall-analytics")).issuedAt(now).expiresAt(now.plusSeconds(600))
                .subject("intruder").claim("role", "PLATFORM_ADMIN").build());
        mockMvc.perform(get("/api/analytics/summary").header("Authorization", "Bearer " + forged))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/health")).andExpect(status().isOk());
    }

    @Test
    void theAdminUiOriginMayCallTheApiOthersMayNot() throws Exception {
        mockMvc.perform(options("/api/analytics/summary")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));

        mockMvc.perform(options("/api/analytics/summary")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/analytics/summary").header("Authorization", bearer("TENANT_ADMIN", 1L)))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"));
    }

    @Test
    void retentionIsEnforcedByATtlIndex() {
        IndexInfo ttl = null;
        for(IndexInfo info : mongoTemplate.indexOps(AccessEventDocument.class).getIndexInfo()) {
            if("timestamp_ttl".equals(info.getName())) {
                ttl = info;
            }
        }
        assertThat(ttl).isNotNull();
        assertThat(ttl.getExpireAfter()).contains(Duration.ofDays(30));
    }

    private static String event(String id, long organizationId, String routeId, int minute, int status,
                                String outcome, long latencyMs, String correlationId) {
        return "{\"eventId\":\"" + id + "\",\"occurredAt\":\"" + BASE.plus(minute, ChronoUnit.MINUTES) + "\"," +
                "\"gatewayInstanceId\":\"gw-1\"," +
                (correlationId == null ? "" : "\"correlationId\":\"" + correlationId + "\",") +
                "\"organizationId\":" + organizationId + ",\"routeId\":\"" + routeId + "\",\"method\":\"GET\"," +
                "\"path\":\"/acme/" + routeId + "/1\",\"status\":" + status + ",\"outcome\":\"" + outcome + "\"," +
                "\"latencyMs\":" + latencyMs + ",\"apiKeyPrefix\":null,\"clientIp\":\"203.0.113.7\"}";
    }

    private static String bearer(String role, Long organizationId) {
        return token(role, organizationId, Arrays.asList("heimdall-management", "heimdall-analytics"));
    }

    private static String token(String role, Long organizationId, List<String> audience) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("heimdall-api-management")
                .audience(audience)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(600))
                .subject("tester")
                .claim("role", role);
        if(organizationId != null) {
            claims.claim("organizationId", organizationId);
        }
        return "Bearer " + sign(SIGNING_KEY, claims.build());
    }

    private static String sign(RSAKey key, JwtClaimsSet claims) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<SecurityContext>(new JWKSet(key)));
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build(), claims)).getTokenValue();
    }
}
