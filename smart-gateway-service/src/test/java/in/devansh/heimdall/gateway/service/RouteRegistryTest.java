package in.devansh.heimdall.gateway.service;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import in.devansh.heimdall.gateway.dto.GatewayRoute;

import static org.assertj.core.api.Assertions.assertThat;

class RouteRegistryTest {

    private final RouteRegistry registry = new RouteRegistry();

    @Test
    void mostSpecificPatternWins() {
        registry.replaceAll(Arrays.asList(
                route("catch-all", "/acme/**"),
                route("orders", "/acme/orders/**")));

        assertThat(registry.find("/acme/orders/42").get().getGatewayRoute().getRouteId()).isEqualTo("orders");
        assertThat(registry.find("/acme/users/7").get().getGatewayRoute().getRouteId()).isEqualTo("catch-all");
        assertThat(registry.find("/other/orders/42")).isEmpty();
    }

    @Test
    void oneInvalidPatternDoesNotBreakOtherTenantsRoutes() {
        registry.replaceAll(Arrays.asList(
                route("broken", "/evil/{"),
                route("missing", null),
                route("orders", "/acme/orders/**")));

        assertThat(registry.find("/acme/orders/42")).isPresent();
    }

    @Test
    void replaceAllSwapsTheWholeRouteSet() {
        registry.replaceAll(Collections.singletonList(route("orders", "/acme/orders/**")));
        registry.replaceAll(Collections.<GatewayRoute>emptyList());

        assertThat(registry.find("/acme/orders/42")).isEmpty();
    }

    static GatewayRoute route(String routeId, String pathPattern) {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId(routeId);
        route.setPathPattern(pathPattern);
        route.setAllowedMethods(Collections.singleton("GET"));
        return route;
    }
}
