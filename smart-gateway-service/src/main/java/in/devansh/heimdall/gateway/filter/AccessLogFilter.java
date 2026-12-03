package in.devansh.heimdall.gateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

import in.devansh.heimdall.gateway.analytics.AccessEvent;
import in.devansh.heimdall.gateway.analytics.AccessEventPublisher;
import in.devansh.heimdall.gateway.metrics.GatewayMetrics;

/**
 * Logs one line per request: method, path, status, gateway outcome, route and duration, and
 * publishes the same facts as an access event for analytics.
 * Runs inside CorrelationIdFilter, so each line carries the correlation ID through the MDC.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AccessLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger("gateway.access");

    private final AccessEventPublisher accessEventPublisher;
    private final GatewayMetrics metrics;
    private final String gatewayInstanceId;

    public AccessLogFilter(AccessEventPublisher accessEventPublisher, GatewayMetrics metrics,
                           @Value("${gateway.instance-id}") String gatewayInstanceId) {
        this.accessEventPublisher = accessEventPublisher;
        this.metrics = metrics;
        this.gatewayInstanceId = gatewayInstanceId;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long startedAt = System.nanoTime();

        try {
            filterChain.doFilter(request, response);
        }
        finally {
            long durationNanos = System.nanoTime() - startedAt;
            long durationMs = durationNanos / 1_000_000;

            log.info("{} {} -> {} outcome={} org={} route={} key={} {}ms",
                    request.getMethod(), request.getRequestURI(), response.getStatus(),
                    attribute(request, GatewayRequestAttributes.OUTCOME),
                    attribute(request, GatewayRequestAttributes.ORGANIZATION_ID),
                    attribute(request, GatewayRequestAttributes.ROUTE_ID),
                    attribute(request, GatewayRequestAttributes.API_KEY_PREFIX),
                    durationMs);

            // Only requests that matched a tenant's route are tenant usage; unmatched traffic
            // (scanners, typos) stays in the log and out of analytics.
            Object organizationId = request.getAttribute(GatewayRequestAttributes.ORGANIZATION_ID);
            metrics.recordRequest((String) request.getAttribute(GatewayRequestAttributes.OUTCOME), response.getStatus(),
                    organizationId instanceof Long ? (Long) organizationId : null,
                    (String) request.getAttribute(GatewayRequestAttributes.ROUTE_ID), durationNanos);
            Object upstreamNanos = request.getAttribute(GatewayRequestAttributes.UPSTREAM_NANOS);
            if(upstreamNanos instanceof Long) {
                metrics.recordUpstream((String) request.getAttribute(GatewayRequestAttributes.OUTCOME),
                        organizationId instanceof Long ? (Long) organizationId : null,
                        (String) request.getAttribute(GatewayRequestAttributes.ROUTE_ID), (Long) upstreamNanos);
            }
            if(organizationId instanceof Long) {
                accessEventPublisher.publish(event(request, response, (Long) organizationId, durationMs));
            }
        }
    }

    private AccessEvent event(HttpServletRequest request, HttpServletResponse response,
                              Long organizationId, long durationMs) {
        AccessEvent event = new AccessEvent();
        event.setEventId(UUID.randomUUID().toString());
        event.setOccurredAt(Instant.now());
        event.setGatewayInstanceId(gatewayInstanceId);
        event.setCorrelationId((String) request.getAttribute(GatewayRequestAttributes.CORRELATION_ID));
        event.setOrganizationId(organizationId);
        event.setRouteId((String) request.getAttribute(GatewayRequestAttributes.ROUTE_ID));
        event.setMethod(request.getMethod());
        event.setPath(request.getRequestURI());
        event.setStatus(response.getStatus());
        event.setOutcome((String) request.getAttribute(GatewayRequestAttributes.OUTCOME));
        event.setLatencyMs(durationMs);
        event.setApiKeyPrefix((String) request.getAttribute(GatewayRequestAttributes.API_KEY_PREFIX));
        event.setClientIp(request.getRemoteAddr());
        return event;
    }

    private static Object attribute(HttpServletRequest request, String name) {
        Object value = request.getAttribute(name);
        return value == null ? "-" : value;
    }
}
