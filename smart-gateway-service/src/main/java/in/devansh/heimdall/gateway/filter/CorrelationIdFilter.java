package in.devansh.heimdall.gateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import in.devansh.heimdall.gateway.proxy.HeaderPolicy;

/**
 * Accepts a well-formed X-Correlation-ID from the client or generates one, exposes it as a
 * request attribute and in the logging MDC, and returns it on every response.
 *
 * The same ID is forwarded to the target (see HeaderPolicy). The target's own X-Correlation-ID
 * is never relayed, so each response carries the header exactly once.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "correlationId";

    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String correlationId = resolve(request.getHeader(HeaderPolicy.CORRELATION_ID));

        request.setAttribute(GatewayRequestAttributes.CORRELATION_ID, correlationId);
        response.setHeader(HeaderPolicy.CORRELATION_ID, correlationId);
        MDC.put(MDC_KEY, correlationId);

        try {
            filterChain.doFilter(request, response);
        }
        finally {
            MDC.remove(MDC_KEY);
        }
    }

    /** Returns the client's ID when it is well-formed, otherwise a new random one. */
    public static String resolve(String candidate) {
        if(candidate != null && VALID.matcher(candidate).matches()) {
            return candidate;
        }
        return UUID.randomUUID().toString();
    }

    /** The request's correlation ID; generates and stores one if the filter did not run. */
    public static String get(ServletRequest request) {
        Object value = request.getAttribute(GatewayRequestAttributes.CORRELATION_ID);

        if(value instanceof String) {
            return (String) value;
        }

        String correlationId = UUID.randomUUID().toString();
        request.setAttribute(GatewayRequestAttributes.CORRELATION_ID, correlationId);
        return correlationId;
    }
}
