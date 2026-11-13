package in.devansh.heimdall.gateway.proxy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.dto.HeaderRule;

import static org.assertj.core.api.Assertions.assertThat;

class HeaderPolicyTest {

    private final HeaderPolicy policy = new HeaderPolicy();

    @Test
    void requestHeadersDropHopByHopSpoofableAndGatewayHeadersThenApplyRules() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/orders/1");
        request.setRemoteAddr("203.0.113.9");
        request.addHeader("Host", "gateway.example.com");
        request.addHeader("Connection", "keep-alive, X-Hop");
        request.addHeader("X-Hop", "drop me (named in Connection)");
        request.addHeader("Keep-Alive", "timeout=5");
        request.addHeader("Transfer-Encoding", "chunked");
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        request.addHeader("Forwarded", "for=1.2.3.4");
        request.addHeader("X-API-Key", "client-gateway-key");
        request.addHeader("X-Correlation-ID", "client-supplied");
        request.addHeader("Authorization", "Bearer end-user-token");
        request.addHeader("X-Remove-Me", "secret");
        request.addHeader("X-Tenant", "client-tries-to-set-this");
        request.addHeader("Accept", "application/json");

        HttpHeaders headers = policy.requestHeaders(request, route(), "correlation-1234");

        assertThat(headers.containsHeader("Host")).isFalse();
        assertThat(headers.containsHeader("Connection")).isFalse();
        assertThat(headers.containsHeader("X-Hop")).isFalse();
        assertThat(headers.containsHeader("Keep-Alive")).isFalse();
        assertThat(headers.containsHeader("Transfer-Encoding")).isFalse();
        assertThat(headers.containsHeader("Forwarded")).isFalse();
        assertThat(headers.containsHeader("X-API-Key")).isFalse();
        assertThat(headers.containsHeader("X-Remove-Me")).isFalse();

        assertThat(headers.getFirst("Authorization")).isEqualTo("Bearer end-user-token");
        assertThat(headers.getFirst("Accept")).isEqualTo("application/json");
        assertThat(headers.get("X-Tenant")).containsExactly("acme");
        assertThat(headers.get("X-Forwarded-For")).containsExactly("203.0.113.9");
        assertThat(headers.getFirst("X-Forwarded-Host")).isEqualTo("gateway.example.com");
        assertThat(headers.getFirst("X-Forwarded-Proto")).isEqualTo("http");
        assertThat(headers.get("X-Correlation-ID")).containsExactly("correlation-1234");
    }

    @Test
    void responseHeadersDropHopByHopAndTargetCorrelationThenApplyRules() {
        Map<String, List<String>> target = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        target.put("Content-Type", Arrays.asList("application/json"));
        target.put("Content-Length", Arrays.asList("42"));
        target.put("Transfer-Encoding", Arrays.asList("chunked"));
        target.put("X-Correlation-ID", Arrays.asList("target-id"));
        target.put("X-Upstream-Secret", Arrays.asList("s3cr3t"));
        target.put("Set-Cookie", Arrays.asList("a=1", "b=2"));

        HttpHeaders headers = policy.responseHeaders(
                java.net.http.HttpHeaders.of(target, (name, value) -> true), route());

        assertThat(headers.getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(headers.get("Set-Cookie")).containsExactly("a=1", "b=2");
        assertThat(headers.getFirst("X-Gateway-Route")).isEqualTo("orders");
        assertThat(headers.containsHeader("Content-Length")).isFalse();
        assertThat(headers.containsHeader("Transfer-Encoding")).isFalse();
        assertThat(headers.containsHeader("X-Correlation-ID")).isFalse();
        assertThat(headers.containsHeader("X-Upstream-Secret")).isFalse();
    }

    static GatewayRoute route() {
        GatewayRoute route = new GatewayRoute();
        route.setRouteId("orders");
        route.setHeaderRules(Arrays.asList(
                rule("REQUEST", "ADD", "X-Tenant", "acme"),
                rule("REQUEST", "REMOVE", "X-Remove-Me", null),
                rule("RESPONSE", "REMOVE", "X-Upstream-Secret", null),
                rule("RESPONSE", "ADD", "X-Gateway-Route", "orders")));
        return route;
    }

    private static HeaderRule rule(String direction, String action, String name, String value) {
        HeaderRule rule = new HeaderRule();
        rule.setDirection(direction);
        rule.setAction(action);
        rule.setHeaderName(name);
        rule.setHeaderValue(value);
        return rule;
    }
}
