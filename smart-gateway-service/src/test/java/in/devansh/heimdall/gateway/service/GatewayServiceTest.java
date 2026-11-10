package in.devansh.heimdall.gateway.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;

import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayPolicyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewayServiceTest {

    private final RouteRegistry routeRegistry = new RouteRegistry();
    private final RateLimitService rateLimitService = mock(RateLimitService.class);
    private final GatewayService gatewayService =
            new GatewayService(routeRegistry, JsonMapper.builder().build(), rateLimitService);

    @BeforeEach
    void routes() {
        GatewayRoute route = RouteRegistryTest.route("orders", "/acme/orders/**");
        route.setRequestsPerMinute(10);
        routeRegistry.replaceAll(Collections.singletonList(route));
    }

    @Test
    void unknownPathIs404WithCorrelationId() {
        ResponseEntity<byte[]> response = gatewayService.handle(request("GET", "/nowhere"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).hasSize(36);
    }

    @Test
    void disallowedMethodIs405WithAllowHeader() {
        ResponseEntity<byte[]> response = gatewayService.handle(request("DELETE", "/acme/orders/1"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getFirst("Allow")).isEqualTo("GET");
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
    void wellFormedCorrelationIdIsKeptAndMalformedOneReplaced() {
        String good = UUID.randomUUID().toString();

        MockHttpServletRequest withGood = request("GET", "/nowhere");
        withGood.addHeader("X-Correlation-ID", good);
        assertThat(gatewayService.handle(withGood).getHeaders().getFirst("X-Correlation-ID")).isEqualTo(good);

        String bad = "x".repeat(200);
        MockHttpServletRequest withBad = request("GET", "/nowhere");
        withBad.addHeader("X-Correlation-ID", bad);
        assertThat(gatewayService.handle(withBad).getHeaders().getFirst("X-Correlation-ID"))
                .isNotEqualTo(bad).hasSize(36);
    }

    private MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr("203.0.113.7");
        return request;
    }
}
