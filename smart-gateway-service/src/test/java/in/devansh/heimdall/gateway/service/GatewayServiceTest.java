package in.devansh.heimdall.gateway.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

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
import java.util.Map;
import java.util.TreeMap;

import in.devansh.heimdall.gateway.auth.ApiKeyRegistry;
import in.devansh.heimdall.gateway.auth.RouteAuthorizer;
import in.devansh.heimdall.gateway.dto.GatewayApiKey;
import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayException;
import in.devansh.heimdall.gateway.exception.GatewayPolicyException;
import in.devansh.heimdall.gateway.filter.GatewayRequestAttributes;
import in.devansh.heimdall.gateway.idempotency.IdempotencyDecision;
import in.devansh.heimdall.gateway.idempotency.IdempotencyLock;
import in.devansh.heimdall.gateway.idempotency.IdempotencyService;
import in.devansh.heimdall.gateway.idempotency.StoredResponse;
import in.devansh.heimdall.gateway.model.RateLimitResult;
import in.devansh.heimdall.gateway.proxy.HeaderPolicy;
import in.devansh.heimdall.gateway.proxy.ProxyClient;
import in.devansh.heimdall.gateway.proxy.ProxyProperties;
import in.devansh.heimdall.gateway.proxy.RequestBodyReader;
import in.devansh.heimdall.gateway.proxy.TargetAddressPolicy;
import in.devansh.heimdall.gateway.proxy.TargetResponse;
import in.devansh.heimdall.gateway.proxy.TargetUriResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GatewayServiceTest {

    private final ProxyProperties properties = new ProxyProperties(Duration.ofSeconds(2),
            Duration.ofSeconds(10), 16, 1024, Duration.ofSeconds(30), "");

    private final RouteRegistry routeRegistry = new RouteRegistry();
    private final RateLimitService rateLimitService = mock(RateLimitService.class);
    private final ProxyClient proxyClient = mock(ProxyClient.class);
    private final IdempotencyService idempotencyService = mock(IdempotencyService.class);

    private final ApiKeyRegistry apiKeyRegistry = new ApiKeyRegistry();

    private final GatewayService gatewayService = new GatewayService(routeRegistry,
            new RouteAuthorizer(apiKeyRegistry), rateLimitService, idempotencyService,
            new GatewayErrorResponder(JsonMapper.builder().build()), new TargetUriResolver(),
            new TargetAddressPolicy(properties), new HeaderPolicy(), new RequestBodyReader(properties),
            proxyClient, properties);

    @BeforeEach
    void routes() {
        GatewayRoute route = RouteRegistryTest.route("orders", "/acme/orders/**");
        route.setAllowedMethods(new HashSet<String>(Arrays.asList("GET", "POST")));
        route.setTargetBaseUrl("http://93.184.215.14:8080");
        route.setTargetPathPrefix("/v1");
        route.setRequestsPerMinute(10);
        route.setResponseTimeoutMs(60_000); // above the 10s cap
        routeRegistry.replaceAll(Collections.singletonList(route));

        when(rateLimitService.check(any(GatewayRoute.class), anyString()))
                .thenReturn(new RateLimitResult(true, 10, 9, 60));
    }

    @Test
    void apiKeyRouteWithoutKeyIs401WithChallengeAndNeverReachesTheTarget() {
        apiKeyRoute();

        MockHttpServletRequest request = request("GET", "/acme/orders/1");
        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getFirst("WWW-Authenticate")).isEqualTo("ApiKey header=\"X-API-Key\"");
        assertThat(request.getAttribute(GatewayRequestAttributes.OUTCOME)).isEqualTo("API_KEY_MISSING");
        verifyNoInteractions(proxyClient, rateLimitService);
    }

    @Test
    void verifiedKeyIsRateLimitedByKeyNotByIp() {
        apiKeyRoute();
        String key = "hk_AbCdEfGh1234_" + "s".repeat(40);
        GatewayApiKey apiKey = new GatewayApiKey();
        apiKey.setOrganizationId(1L);
        apiKey.setKeyPrefix("AbCdEfGh1234");
        apiKey.setKeyHash(HexFormat.of().formatHex(sha256(key)));
        apiKeyRegistry.replaceAll(Collections.singletonList(apiKey));
        when(proxyClient.forward(anyString(), any(URI.class), any(HttpHeaders.class), any(byte[].class),
                any(Duration.class))).thenReturn(targetResponse(200, "ok"));

        MockHttpServletRequest request = request("GET", "/acme/orders/1");
        request.addHeader("X-API-Key", key);

        assertThat(gatewayService.handle(request).getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(rateLimitService).check(any(GatewayRoute.class), eq("key:AbCdEfGh1234"));
        assertThat(request.getAttribute(GatewayRequestAttributes.API_KEY_PREFIX)).isEqualTo("AbCdEfGh1234");
    }

    @Test
    void anonymousClientsAreRateLimitedByIp() {
        when(proxyClient.forward(anyString(), any(URI.class), any(HttpHeaders.class), any(byte[].class),
                any(Duration.class))).thenReturn(targetResponse(200, "ok"));

        gatewayService.handle(request("GET", "/acme/orders/1"));

        verify(rateLimitService).check(any(GatewayRoute.class), eq("ip:203.0.113.7"));
    }

    @Test
    void storedResponseIsReplayedWithoutCallingTheTarget() {
        StoredResponse stored = new StoredResponse();
        stored.setStatus(201);
        stored.getHeaders().put("Content-Type", Collections.singletonList("application/json"));
        stored.setBody("{\"id\":42}".getBytes(StandardCharsets.UTF_8));
        stored.setBodyStored(true);
        when(idempotencyService.begin(any(), anyString(), any(), anyString(), any()))
                .thenReturn(IdempotencyDecision.replay(stored));

        MockHttpServletRequest request = request("POST", "/acme/orders/1");
        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"id\":42}");
        assertThat(response.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("9");
        assertThat(request.getAttribute(GatewayRequestAttributes.OUTCOME)).isEqualTo("IDEMPOTENT_REPLAY");
        verifyNoInteractions(proxyClient);
    }

    @Test
    void targetResponseIsStoredForTheClaimedKey() {
        IdempotencyLock lock = new IdempotencyLock("k", "t");
        when(idempotencyService.begin(any(), anyString(), any(), anyString(), any()))
                .thenReturn(IdempotencyDecision.proceed(lock));
        when(proxyClient.forward(anyString(), any(URI.class), any(HttpHeaders.class), any(byte[].class),
                any(Duration.class))).thenReturn(targetResponse(201, "created"));

        gatewayService.handle(request("POST", "/acme/orders/1"));

        verify(idempotencyService).complete(eq(lock), eq(201), any(HttpHeaders.class), any(byte[].class));
        verify(idempotencyService, never()).release(any());
    }

    @Test
    void claimIsReleasedWhenTheRequestFailsBeforeReachingTheTarget() {
        routeRegistry.find("/acme/orders/1").get().getGatewayRoute().setTargetBaseUrl("http://127.0.0.1:9");
        IdempotencyLock lock = new IdempotencyLock("k", "t");
        when(idempotencyService.begin(any(), anyString(), any(), anyString(), any()))
                .thenReturn(IdempotencyDecision.proceed(lock));

        ResponseEntity<byte[]> response = gatewayService.handle(request("POST", "/acme/orders/1"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        verify(idempotencyService).release(lock);
        verifyNoInteractions(proxyClient);
    }

    @Test
    void claimIsKeptWhenTheOutcomeAtTheTargetIsUnknown() {
        IdempotencyLock lock = new IdempotencyLock("k", "t");
        when(idempotencyService.begin(any(), anyString(), any(), anyString(), any()))
                .thenReturn(IdempotencyDecision.proceed(lock));
        when(proxyClient.forward(anyString(), any(URI.class), any(HttpHeaders.class), any(byte[].class),
                any(Duration.class))).thenThrow(new GatewayException(HttpStatus.GATEWAY_TIMEOUT,
                "The target did not respond in time", "TARGET_TIMEOUT"));

        assertThat(gatewayService.handle(request("POST", "/acme/orders/1")).getStatusCode())
                .isEqualTo(HttpStatus.GATEWAY_TIMEOUT);

        verify(idempotencyService, never()).release(any());
        verify(idempotencyService, never()).complete(any(), anyInt(), any(), any());
    }

    private void apiKeyRoute() {
        GatewayRoute route = routeRegistry.find("/acme/orders/1").get().getGatewayRoute();
        route.setAuthMode("API_KEY");
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        }
        catch(NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void forwardsToRewrittenTargetWithCappedTimeoutAndRateLimitHeaders() {
        when(proxyClient.forward(anyString(), any(URI.class), any(HttpHeaders.class), any(byte[].class),
                any(Duration.class))).thenReturn(targetResponse(201, "created"));

        MockHttpServletRequest request = request("POST", "/acme/orders/42");
        request.setQueryString("expand=items");
        request.setContent("{}".getBytes(StandardCharsets.UTF_8));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        ArgumentCaptor<URI> target = ArgumentCaptor.forClass(URI.class);
        verify(proxyClient).forward(eq("POST"), target.capture(), any(HttpHeaders.class), any(byte[].class),
                eq(Duration.ofSeconds(10)));

        assertThat(target.getValue().toString()).isEqualTo("http://93.184.215.14:8080/v1/42?expand=items");
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("created");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("9");
        assertThat(request.getAttribute(GatewayRequestAttributes.OUTCOME)).isEqualTo("FORWARDED");
        assertThat(request.getAttribute(GatewayRequestAttributes.ROUTE_ID)).isEqualTo("orders");
    }

    @Test
    void unknownPathIs404() {
        MockHttpServletRequest request = request("GET", "/nowhere");

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(request.getAttribute(GatewayRequestAttributes.OUTCOME)).isEqualTo("ROUTE_NOT_FOUND");
    }

    @Test
    void disallowedMethodIs405WithAllowHeader() {
        ResponseEntity<byte[]> response = gatewayService.handle(request("DELETE", "/acme/orders/1"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getFirst("Allow")).contains("GET", "POST");
    }

    @Test
    void rateLimiterOutageIsClean503() {
        when(rateLimitService.check(any(GatewayRoute.class), anyString())).thenThrow(
                new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Rate limiting is temporarily unavailable", "POLICY_UNAVAILABLE"));

        ResponseEntity<byte[]> response = gatewayService.handle(request("GET", "/acme/orders/1"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8))
                .contains("Rate limiting is temporarily unavailable");
    }

    @Test
    void targetFailureBecomesJsonErrorAndKeepsRateLimitHeaders() {
        when(proxyClient.forward(anyString(), any(URI.class), any(HttpHeaders.class), any(byte[].class),
                any(Duration.class))).thenThrow(new GatewayException(HttpStatus.GATEWAY_TIMEOUT,
                "The target did not respond in time", "TARGET_TIMEOUT"));

        MockHttpServletRequest request = request("GET", "/acme/orders/1");
        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("10");
        assertThat(request.getAttribute(GatewayRequestAttributes.OUTCOME)).isEqualTo("TARGET_TIMEOUT");
    }

    @Test
    void oversizedBodyIs413() {
        MockHttpServletRequest request = request("POST", "/acme/orders/1");
        request.setContent(new byte[17]);

        assertThat(gatewayService.handle(request).getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
    }

    @Test
    void ambiguousPathIs400() {
        assertThat(gatewayService.handle(request("GET", "/acme/orders/..;/admin")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private static TargetResponse targetResponse(int status, String body) {
        Map<String, List<String>> headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        headers.put("Content-Type", Collections.singletonList("text/plain"));
        return new TargetResponse(status, java.net.http.HttpHeaders.of(headers, (n, v) -> true),
                body.getBytes(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr("203.0.113.7");
        return request;
    }
}
