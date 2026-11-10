package in.devansh.heimdall.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Collections;

import in.devansh.heimdall.gateway.client.ManagementApiClient;
import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.service.RouteRegistry;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Boots the gateway against real Redis and Kafka, with the management API mocked, and checks
 * that Redis-backed rate limiting works end to end.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(SmartGatewayServiceApplicationTests.Containers.class)
@TestPropertySource(properties = {
        "GATEKEEPER_GATEWAY_PASSWORD=test-gateway-service-password",
        "GATEKEEPER_REDIS_PASSWORD="
})
@Testcontainers(disabledWithoutDocker = true)
class SmartGatewayServiceApplicationTests {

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

    @MockitoBean
    private ManagementApiClient managementApiClient;

    @Autowired
    private RouteRegistry routeRegistry;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void rateLimitIsEnforcedThroughRedis() throws Exception {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId("orders");
        route.setPathPattern("/acme/orders/**");
        route.setAllowedMethods(Collections.singleton("GET"));
        route.setRequestsPerMinute(2);
        when(managementApiClient.fetchActiveRoutes()).thenReturn(Collections.singletonList(route));
        routeRegistry.replaceAll(managementApiClient.fetchActiveRoutes());

        // Forwarding arrives in Phase 1; until then an allowed request ends with 501.
        mockMvc.perform(get("/acme/orders/1").with(user("tester")))
                .andExpect(status().isNotImplemented())
                .andExpect(header().string("X-RateLimit-Remaining", "1"));

        mockMvc.perform(get("/acme/orders/1").with(user("tester")))
                .andExpect(status().isNotImplemented())
                .andExpect(header().string("X-RateLimit-Remaining", "0"));

        mockMvc.perform(get("/acme/orders/1").with(user("tester")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }
}
