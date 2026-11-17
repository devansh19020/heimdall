package in.devansh.heimdall.gateway.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;

import in.devansh.heimdall.gateway.dto.GatewayApiKey;
import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RouteAuthorizerTest {

    static final String KEY = "hk_AbCdEfGh1234_" + "s".repeat(40);
    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");

    private final ApiKeyRegistry registry = new ApiKeyRegistry();
    private final RouteAuthorizer authorizer = new RouteAuthorizer(registry, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void keys() {
        registry.replaceAll(Collections.singletonList(apiKey(KEY, 1L, null, "orders:read", "orders:write")));
    }

    @Test
    void openRoutesIgnoreKeys() {
        GatewayRoute route = route("NONE");

        assertThat(authorizer.authorize(route, request(null))).isNull();
        assertThat(authorizer.authorize(route, request("garbage"))).isNull();
    }

    @Test
    void validKeyOfTheRoutesOrganizationWithRequiredScopesIsAccepted() {
        GatewayRoute route = route("API_KEY", "orders:read");

        GatewayApiKey apiKey = authorizer.authorize(route, request(KEY));

        assertThat(apiKey.getKeyPrefix()).isEqualTo("AbCdEfGh1234");
    }

    @Test
    void missingMalformedUnknownOrWrongSecretKeysAre401() {
        GatewayRoute route = route("API_KEY");

        assertRejected(route, request(null), 401, "API_KEY_MISSING");
        assertRejected(route, request("not-a-key"), 401, "API_KEY_INVALID");
        assertRejected(route, request("hk_ZZZZZZZZZZZZ_" + "s".repeat(40)), 401, "API_KEY_INVALID");
        assertRejected(route, request("hk_AbCdEfGh1234_" + "x".repeat(40)), 401, "API_KEY_INVALID");

        MockHttpServletRequest twoKeys = request(KEY);
        twoKeys.addHeader("X-API-Key", KEY);
        assertRejected(route, twoKeys, 401, "API_KEY_INVALID");
    }

    @Test
    void expiredKeyIs401() {
        registry.replaceAll(Collections.singletonList(apiKey(KEY, 1L, NOW, "orders:read")));

        assertRejected(route("API_KEY"), request(KEY), 401, "API_KEY_EXPIRED");
    }

    @Test
    void keyOfAnotherOrganizationOrWithoutTheScopeIs403() {
        GatewayRoute otherOrganization = route("API_KEY");
        otherOrganization.setOrganizationId(2L);

        assertRejected(otherOrganization, request(KEY), 403, "API_KEY_FORBIDDEN");
        assertRejected(route("API_KEY", "orders:read", "admin"), request(KEY), 403, "API_KEY_FORBIDDEN");
    }

    private void assertRejected(GatewayRoute route, MockHttpServletRequest request, int status, String outcome) {
        assertThatThrownBy(() -> authorizer.authorize(route, request))
                .isInstanceOf(GatewayException.class)
                .satisfies(e -> {
                    assertThat(((GatewayException) e).getStatus().value()).isEqualTo(status);
                    assertThat(((GatewayException) e).getOutcome()).isEqualTo(outcome);
                });
    }

    static GatewayApiKey apiKey(String key, Long organizationId, Instant expiresAt, String... scopes) {
        GatewayApiKey apiKey = new GatewayApiKey();
        apiKey.setOrganizationId(organizationId);
        apiKey.setKeyPrefix(key.substring(3, 15));
        apiKey.setKeyHash(HexFormat.of().formatHex(RouteAuthorizer.sha256(key)));
        apiKey.setScopes(new HashSet<String>(Arrays.asList(scopes)));
        apiKey.setExpiresAt(expiresAt);
        return apiKey;
    }

    private static GatewayRoute route(String authMode, String... requiredScopes) {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId("orders");
        route.setAuthMode(authMode);
        route.setRequiredScopes(new HashSet<String>(Arrays.asList(requiredScopes)));
        return route;
    }

    private static MockHttpServletRequest request(String apiKey) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/acme/orders");
        if(apiKey != null) {
            request.addHeader("X-API-Key", apiKey);
        }
        return request;
    }
}
