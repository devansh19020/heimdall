package in.devansh.heimdall.gateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Logs one line per request: method, path, status, gateway outcome, route and duration.
 * Runs inside CorrelationIdFilter, so each line carries the correlation ID through the MDC.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AccessLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger("gateway.access");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long startedAt = System.nanoTime();

        try {
            filterChain.doFilter(request, response);
        }
        finally {
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000;

            log.info("{} {} -> {} outcome={} org={} route={} key={} {}ms",
                    request.getMethod(), request.getRequestURI(), response.getStatus(),
                    attribute(request, GatewayRequestAttributes.OUTCOME),
                    attribute(request, GatewayRequestAttributes.ORGANIZATION_ID),
                    attribute(request, GatewayRequestAttributes.ROUTE_ID),
                    attribute(request, GatewayRequestAttributes.API_KEY_PREFIX),
                    durationMs);
        }
    }

    private static Object attribute(HttpServletRequest request, String name) {
        Object value = request.getAttribute(name);
        return value == null ? "-" : value;
    }
}
