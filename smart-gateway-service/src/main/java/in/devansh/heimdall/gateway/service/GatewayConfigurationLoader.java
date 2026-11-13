package in.devansh.heimdall.gateway.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import in.devansh.heimdall.gateway.dto.GatewayRoute;

import java.util.List;

import in.devansh.heimdall.gateway.client.ManagementApiClient;

/**
 * Loads all active routes from API Management: at startup (failing startup if it can't),
 * whenever a configuration event arrives, and periodically as a safety net for lost events.
 */
@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(GatewayConfigurationLoader.class);

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient,
                                      RouteRegistry routeRegistry) {

        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
    }

    @Override
    public void run(ApplicationArguments arguments) {
       refresh();
    }

    /** Serialized, so a Kafka-triggered and a scheduled reload never interleave. */
    public synchronized void refresh() {
        List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();

        if(routes == null) {
            // Never wipe the routing table because of an empty or unreadable response.
            throw new IllegalStateException("API Management returned no route list");
        }

        routeRegistry.replaceAll(routes);
        log.info("Gateway configuration loaded: {} active routes", routes.size());
    }

    @Scheduled(fixedDelayString = "${gateway.config.refresh-interval-ms}",
            initialDelayString = "${gateway.config.refresh-interval-ms}")
    public void scheduledRefresh() {
        try {
            refresh();
        }
        catch(RuntimeException exception) {
            log.warn("Periodic configuration refresh failed, keeping current routes: {}", exception.getMessage());
        }
    }
}
