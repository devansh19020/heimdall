package in.devansh.heimdall.gateway.idempotency;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayException;
import in.devansh.heimdall.gateway.proxy.ProxyProperties;
import in.devansh.heimdall.gateway.support.TestTarget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The claim/complete/release logic lives in Lua scripts, so it is tested against real Redis. */
@Testcontainers(disabledWithoutDocker = true)
class IdempotencyServiceIntegrationTest {

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:8-alpine")).withExposedPorts(6379);

    private static final ProxyProperties PROXY = new ProxyProperties(Duration.ofSeconds(1),
            Duration.ofMillis(100), 1024, 1024, Duration.ofSeconds(30), "");

    private static LettuceConnectionFactory connectionFactory;
    private static IdempotencyService service;

    private final GatewayRoute route = route(true);
    private String client;

    @BeforeAll
    static void connect() {
        connectionFactory = connectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        service = service(connectionFactory, Duration.ofMillis(500), 16);
    }

    @AfterAll
    static void disconnect() {
        connectionFactory.destroy();
    }

    @BeforeEach
    void uniqueClient() {
        client = "ip:" + UUID.randomUUID();
    }

    @Test
    void notApplicableWithoutTheRouteFlagOrForOtherMethods() {
        assertThat(service.begin(route(false), client, post("k1"), "/acme/pay", body("{}"))).isNull();

        MockHttpServletRequest get = post("k1");
        get.setMethod("GET");
        assertThat(service.begin(route, client, get, "/acme/pay", body(""))).isNull();
    }

    @Test
    void completedResponseIsReplayedToRetries() {
        IdempotencyDecision first = service.begin(route, client, post("k1"), "/acme/pay", body("{\"amount\":5}"));
        assertThat(first.isReplay()).isFalse();

        HttpHeaders headers = new HttpHeaders();
        headers.add("Content-Type", "application/json");
        headers.add("Set-Cookie", "a=1");
        headers.add("Set-Cookie", "b=2");
        service.complete(first.getLock(), 201, headers, body("{\"id\":42}"));

        IdempotencyDecision retry = service.begin(route, client, post("k1"), "/acme/pay", body("{\"amount\":5}"));

        assertThat(retry.isReplay()).isTrue();
        assertThat(retry.getReplay().getStatus()).isEqualTo(201);
        assertThat(retry.getReplay().getHeaders().get("Set-Cookie")).containsExactly("a=1", "b=2");
        assertThat(new String(retry.getReplay().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"id\":42}");
    }

    @Test
    void retryWhileInFlightIs409AndReuseWithAnotherRequestIs422() {
        service.begin(route, client, post("k1"), "/acme/pay", body("{\"amount\":5}"));

        assertRejected(() -> service.begin(route, client, post("k1"), "/acme/pay", body("{\"amount\":5}")),
                409, "IDEMPOTENCY_IN_PROGRESS");
        assertRejected(() -> service.begin(route, client, post("k1"), "/acme/pay", body("{\"amount\":6}")),
                422, "IDEMPOTENCY_KEY_REUSED");
        assertRejected(() -> service.begin(route, client, post("k1"), "/acme/other", body("{\"amount\":5}")),
                422, "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void keysAreScopedToTheClient() {
        service.begin(route, client, post("k1"), "/acme/pay", body("{}"));

        IdempotencyDecision otherClient = service.begin(route, client + "-other", post("k1"), "/acme/pay", body("{}"));

        assertThat(otherClient.isReplay()).isFalse();
        assertThat(otherClient.getLock()).isNotNull();
    }

    @Test
    void releasedOrExpiredClaimsCanBeTakenAgain() throws Exception {
        IdempotencyDecision first = service.begin(route, client, post("released"), "/acme/pay", body("{}"));
        service.release(first.getLock());
        assertThat(service.begin(route, client, post("released"), "/acme/pay", body("{}")).getLock()).isNotNull();

        service.begin(route, client, post("expired"), "/acme/pay", body("{}"));
        Thread.sleep(700); // lock-ttl is 500 ms
        assertThat(service.begin(route, client, post("expired"), "/acme/pay", body("{}")).getLock()).isNotNull();
    }

    @Test
    void targetSaying429Or503ReleasesTheKeyInsteadOfStoringIt() {
        IdempotencyDecision first = service.begin(route, client, post("k1"), "/acme/pay", body("{}"));
        service.complete(first.getLock(), 503, new HttpHeaders(), body("busy"));

        assertThat(service.begin(route, client, post("k1"), "/acme/pay", body("{}")).getLock()).isNotNull();
    }

    @Test
    void responseTooLargeToStoreIsNotReplayedButStillBlocksDuplicates() {
        IdempotencyDecision first = service.begin(route, client, post("k1"), "/acme/pay", body("{}"));
        service.complete(first.getLock(), 200, new HttpHeaders(), new byte[17]); // limit is 16 bytes

        assertRejected(() -> service.begin(route, client, post("k1"), "/acme/pay", body("{}")),
                409, "IDEMPOTENCY_RESPONSE_UNAVAILABLE");
    }

    @Test
    void lateCompletionAfterTheClaimWasTakenOverChangesNothing() {
        IdempotencyDecision first = service.begin(route, client, post("k1"), "/acme/pay", body("{}"));
        service.release(first.getLock());
        IdempotencyDecision second = service.begin(route, client, post("k1"), "/acme/pay", body("{}"));

        service.complete(first.getLock(), 200, new HttpHeaders(), body("stale"));

        assertRejected(() -> service.begin(route, client, post("k1"), "/acme/pay", body("{}")),
                409, "IDEMPOTENCY_IN_PROGRESS");
        assertThat(second.getLock()).isNotNull();
    }

    @Test
    void missingOrMalformedKeysAre400() {
        MockHttpServletRequest missing = new MockHttpServletRequest("POST", "/acme/pay");
        assertRejected(() -> service.begin(route, client, missing, "/acme/pay", body("{}")),
                400, "IDEMPOTENCY_KEY_MISSING");

        assertRejected(() -> service.begin(route, client, post("has space"), "/acme/pay", body("{}")),
                400, "IDEMPOTENCY_KEY_INVALID");
        assertRejected(() -> service.begin(route, client, post("x".repeat(256)), "/acme/pay", body("{}")),
                400, "IDEMPOTENCY_KEY_INVALID");

        MockHttpServletRequest twice = post("k1");
        twice.addHeader("Idempotency-Key", "k2");
        assertRejected(() -> service.begin(route, client, twice, "/acme/pay", body("{}")),
                400, "IDEMPOTENCY_KEY_INVALID");
    }

    @Test
    void redisOutageFailsClosedWith503() throws Exception {
        LettuceConnectionFactory down = connectionFactory("127.0.0.1", TestTarget.closedPort());
        try {
            IdempotencyService unavailable = service(down, Duration.ofSeconds(1), 16);

            assertRejected(() -> unavailable.begin(route, client, post("k1"), "/acme/pay", body("{}")),
                    503, "POLICY_UNAVAILABLE");
        }
        finally {
            down.destroy();
        }
    }

    @Test
    void lockTtlMustOutlastTheLongestRequest() {
        assertThatThrownBy(() -> service(connectionFactory, Duration.ofMillis(100), 16))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("lock-ttl");
    }

    private static void assertRejected(Runnable call, int status, String outcome) {
        assertThatThrownBy(call::run)
                .isInstanceOf(GatewayException.class)
                .satisfies(e -> {
                    assertThat(((GatewayException) e).getStatus().value()).isEqualTo(status);
                    assertThat(((GatewayException) e).getOutcome()).isEqualTo(outcome);
                });
    }

    private static IdempotencyService service(LettuceConnectionFactory factory, Duration lockTtl, long maxBytes) {
        return new IdempotencyService(new StringRedisTemplate(factory), JsonMapper.builder().build(),
                new IdempotencyProperties(Duration.ofMinutes(5), lockTtl, maxBytes), PROXY);
    }

    private static LettuceConnectionFactory connectionFactory(String host, int port) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }

    private static GatewayRoute route(boolean idempotencyEnabled) {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId("payments");
        route.setIdempotencyEnabled(idempotencyEnabled);
        return route;
    }

    private static MockHttpServletRequest post(String idempotencyKey) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/acme/pay");
        request.addHeader("Idempotency-Key", idempotencyKey);
        return request;
    }

    private static byte[] body(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
