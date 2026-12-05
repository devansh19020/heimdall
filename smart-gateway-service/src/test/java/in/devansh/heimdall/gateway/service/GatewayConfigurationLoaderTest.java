package in.devansh.heimdall.gateway.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collections;

import in.devansh.heimdall.gateway.auth.ApiKeyRegistry;
import in.devansh.heimdall.gateway.client.ManagementApiClient;
import in.devansh.heimdall.gateway.dto.GatewayApiKey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatewayConfigurationLoaderTest {

    private final ManagementApiClient client = mock(ManagementApiClient.class);
    private final RouteRegistry routeRegistry = new RouteRegistry();
    private final ApiKeyRegistry apiKeyRegistry = new ApiKeyRegistry();

    @Test
    void startupRetriesUntilManagementAnswers() throws Exception {
        when(client.fetchActiveRoutes())
                .thenThrow(new IllegalStateException("connection refused"))
                .thenThrow(new IllegalStateException("connection refused"))
                .thenReturn(Collections.singletonList(RouteRegistryTest.route("orders", "/acme/orders/**")));
        when(client.fetchActiveApiKeys()).thenReturn(Collections.<GatewayApiKey>emptyList());

        GatewayConfigurationLoader loader = loader(Duration.ofSeconds(30), Duration.ofMillis(10));
        loader.run(null);

        verify(client, times(3)).fetchActiveRoutes();
        assertThat(routeRegistry.find("/acme/orders/1")).isPresent();
        assertThat(loader.getLastSuccessfulRefreshAt()).isPositive();
        assertThat(loader.getFailedRefreshes()).isEqualTo(2);
    }

    @Test
    void startupFailsAtOnceWithoutATimeout() {
        when(client.fetchActiveRoutes()).thenThrow(new IllegalStateException("connection refused"));

        GatewayConfigurationLoader loader = loader(Duration.ZERO, Duration.ofMillis(10));

        assertThatThrownBy(() -> loader.run(null)).hasMessage("connection refused");
        verify(client, times(1)).fetchActiveRoutes();
    }

    @Test
    void startupFailsOnceTheTimeoutHasPassed() {
        when(client.fetchActiveRoutes()).thenThrow(new IllegalStateException("connection refused"));

        GatewayConfigurationLoader loader = loader(Duration.ofMillis(100), Duration.ofMillis(10));

        assertThatThrownBy(() -> loader.run(null)).hasMessage("connection refused");
        assertThat(loader.getFailedRefreshes()).isGreaterThan(1);
    }

    private GatewayConfigurationLoader loader(Duration timeout, Duration retryInterval) {
        return new GatewayConfigurationLoader(client, routeRegistry, apiKeyRegistry, timeout, retryInterval);
    }
}
