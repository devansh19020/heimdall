package in.devansh.heimdall.gateway.metrics;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

import in.devansh.heimdall.gateway.analytics.AccessEventPublisher;
import in.devansh.heimdall.gateway.auth.ApiKeyRegistry;
import in.devansh.heimdall.gateway.service.GatewayConfigurationLoader;
import in.devansh.heimdall.gateway.service.RouteRegistry;

/**
 * The gateway's Prometheus metrics (served on the management port at /actuator/prometheus):
 *
 *   heimdall_gateway_requests_seconds       every request: outcome, status class, route, organization
 *                                           (RATE_LIMITED, TARGET_TIMEOUT, ... are outcomes)
 *   heimdall_gateway_upstream_seconds       time waiting for the target, per route
 *   heimdall_gateway_access_events_*        analytics events dropped (queue full), failed (Kafka), queued
 *   heimdall_gateway_routes / _api_keys     configuration currently loaded
 *   heimdall_gateway_config_*               seconds since the last good reload, failed reloads
 *
 * Request tags come from configuration (route and organization ids), never from the URL, so
 * the number of series is bounded by the number of routes, not by traffic.
 */
@Component
public class GatewayMetrics {

    static final String NONE = "none";

    private final MeterRegistry registry;

    public GatewayMetrics(MeterRegistry registry, AccessEventPublisher accessEvents, RouteRegistry routes,
                          ApiKeyRegistry apiKeys, GatewayConfigurationLoader configuration) {
        this.registry = registry;

        FunctionCounter.builder("heimdall.gateway.access_events.dropped", accessEvents, AccessEventPublisher::getDroppedCount)
                .description("Access events dropped because the publish queue was full").register(registry);
        FunctionCounter.builder("heimdall.gateway.access_events.failed", accessEvents, AccessEventPublisher::getFailedCount)
                .description("Access events Kafka did not accept").register(registry);
        Gauge.builder("heimdall.gateway.access_events.queued", accessEvents, AccessEventPublisher::getQueuedCount)
                .description("Access events waiting to be sent").register(registry);

        Gauge.builder("heimdall.gateway.routes", routes, RouteRegistry::size)
                .description("Routes loaded and matched against requests").register(registry);
        Gauge.builder("heimdall.gateway.api_keys", apiKeys, ApiKeyRegistry::size)
                .description("Active API keys loaded").register(registry);
        Gauge.builder("heimdall.gateway.config.age", configuration, GatewayMetrics::secondsSinceRefresh)
                .baseUnit("seconds")
                .description("Time since configuration last loaded from API Management").register(registry);
        FunctionCounter.builder("heimdall.gateway.config.failed_reloads", configuration,
                        GatewayConfigurationLoader::getFailedRefreshes)
                .description("Configuration reloads that failed and kept the previous routes").register(registry);
    }

    public void recordRequest(String outcome, int status, Long organizationId, String routeId, long durationNanos) {
        Timer.builder("heimdall.gateway.requests")
                .description("Requests handled by the gateway, from arrival to response")
                .tags(Tags.of(
                        "outcome", outcome == null ? "UNKNOWN" : outcome,
                        "status", statusClass(status),
                        "organization", organizationId == null ? NONE : organizationId.toString(),
                        "route", routeId == null ? NONE : routeId))
                .publishPercentileHistogram()
                .register(registry)
                .record(durationNanos, TimeUnit.NANOSECONDS);
    }

    /** Time spent waiting for the target, so gateway overhead and target slowness can be told apart. */
    public void recordUpstream(String outcome, Long organizationId, String routeId, long durationNanos) {
        Timer.builder("heimdall.gateway.upstream")
                .description("Time from sending a request to the target until its response was read")
                .tags(Tags.of(
                        "outcome", outcome == null ? "UNKNOWN" : outcome,
                        "organization", organizationId == null ? NONE : organizationId.toString(),
                        "route", routeId == null ? NONE : routeId))
                .publishPercentileHistogram()
                .register(registry)
                .record(durationNanos, TimeUnit.NANOSECONDS);
    }

    static String statusClass(int status) {
        return status >= 100 && status < 600 ? (status / 100) + "xx" : "unknown";
    }

    private static double secondsSinceRefresh(GatewayConfigurationLoader configuration) {
        long last = configuration.getLastSuccessfulRefreshAt();
        return last == 0 ? Double.NaN : (System.currentTimeMillis() - last) / 1000.0;
    }
}
