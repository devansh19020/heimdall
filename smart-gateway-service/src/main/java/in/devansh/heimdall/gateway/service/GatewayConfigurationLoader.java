package in.devansh.heimdall.gateway.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import in.devansh.heimdall.gateway.auth.ApiKeyRegistry;
import in.devansh.heimdall.gateway.dto.GatewayApiKey;
import in.devansh.heimdall.gateway.dto.GatewayRoute;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import in.devansh.heimdall.gateway.client.ManagementApiClient;

/**
 * Loads all active routes and API keys from API Management: at startup (failing startup if it can't,
 * after retrying for up to gateway.config.startup-timeout), whenever a configuration event arrives,
 * and periodically as a safety net for lost events.
 */
@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(GatewayConfigurationLoader.class);

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;
    private final ApiKeyRegistry apiKeyRegistry;
    private final Duration startupTimeout;
    private final Duration startupRetryInterval;

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient,
                                      RouteRegistry routeRegistry, ApiKeyRegistry apiKeyRegistry,
                                      @Value("${gateway.config.startup-timeout}") Duration startupTimeout,
                                      @Value("${gateway.config.startup-retry-interval}") Duration startupRetryInterval) {

        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
        this.apiKeyRegistry = apiKeyRegistry;
        this.startupTimeout = startupTimeout;
        this.startupRetryInterval = startupRetryInterval;
    }

    /**
     * Loads the configuration once at startup. With a zero startup-timeout (the default) a failure
     * fails startup at once; otherwise the load is retried until the timeout passes, for hosts where
     * API Management may still be starting (e.g. waking from idle) when the gateway starts.
     */
    @Override
    public void run(ApplicationArguments arguments) throws InterruptedException {
        long deadline = System.nanoTime() + startupTimeout.toNanos();
        while(true) {
            try {
                refresh();
                return;
            }
            catch(RuntimeException exception) {
                if(System.nanoTime() + startupRetryInterval.toNanos() > deadline) {
                    throw exception;
                }
                log.warn("Could not load configuration from API Management, retrying in {}: {}",
                        startupRetryInterval, exception.getMessage());
                Thread.sleep(startupRetryInterval.toMillis());
            }
        }
    }

    /** When configuration last loaded successfully (epoch ms), 0 before the first load. */
    private volatile long lastSuccessfulRefreshAt;
    private final AtomicLong failedRefreshes = new AtomicLong();

    /** Serialized, so a Kafka-triggered and a scheduled reload never interleave. */
    public synchronized void refresh() {
        try {
            load();
            lastSuccessfulRefreshAt = System.currentTimeMillis();
        }
        catch(RuntimeException exception) {
            failedRefreshes.incrementAndGet();
            throw exception;
        }
    }

    public long getLastSuccessfulRefreshAt() {
        return lastSuccessfulRefreshAt;
    }

    public long getFailedRefreshes() {
        return failedRefreshes.get();
    }

    private void load() {
        List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();
        List<GatewayApiKey> apiKeys = managementApiClient.fetchActiveApiKeys();

        // Never wipe the routing table or the keys because of an empty or unreadable response,
        // and fetch both before swapping either, so a half-failed reload changes nothing.
        if(routes == null) {
            throw new IllegalStateException("API Management returned no route list");
        }
        if(apiKeys == null) {
            throw new IllegalStateException("API Management returned no API key list");
        }

        routeRegistry.replaceAll(routes);
        apiKeyRegistry.replaceAll(apiKeys);
        log.info("Gateway configuration loaded: {} active routes, {} active API keys",
                routes.size(), apiKeys.size());
    }

    @Scheduled(fixedDelayString = "${gateway.config.refresh-interval-ms}",
            initialDelayString = "${gateway.config.refresh-interval-ms}")
    public void scheduledRefresh() {
        try {
            refresh();
        }
        catch(RuntimeException exception) {
            log.warn("Periodic configuration refresh failed, keeping current routes and keys: {}", exception.getMessage());
        }
    }
}
