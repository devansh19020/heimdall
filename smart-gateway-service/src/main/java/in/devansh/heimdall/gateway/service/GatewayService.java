package in.devansh.heimdall.gateway.service;

import in.devansh.heimdall.gateway.dto.GatewayErrorResponse;
import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayPolicyException;
import in.devansh.heimdall.gateway.model.CompiledRoute;
import in.devansh.heimdall.gateway.model.RateLimitResult;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class GatewayService {

    private static final Pattern VALID_CORRELATION_ID = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    private final RouteRegistry routeRegistry;
    private final ObjectMapper objectMapper;
    private final RateLimitService rateLimitService;

    public GatewayService(RouteRegistry routeRegistry, ObjectMapper objectMapper,
                          RateLimitService rateLimitService) {
        this.routeRegistry = routeRegistry;
        this.objectMapper = objectMapper;
        this.rateLimitService = rateLimitService;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request) {
        long startedAt = System.nanoTime();

        String outcome = "TARGET_ERROR";
        int statusCode = HttpStatus.INTERNAL_SERVER_ERROR.value();
        boolean rateLimited = false;
        HttpHeaders policyHeaders = new HttpHeaders();

        String correlationId = correlationId(request);

        Optional<CompiledRoute> matchedRoute = routeRegistry.find(request.getRequestURI());

        if(!matchedRoute.isPresent()) {
            outcome = "ROUTE_NOT_FOUND";
            statusCode = HttpStatus.NOT_FOUND.value();

            return error(HttpStatus.NOT_FOUND, "No active route matches this request",
                    correlationId, null);
        }

        CompiledRoute compiledRoute = matchedRoute.get();
        GatewayRoute route = compiledRoute.getGatewayRoute();

        if(!route.getAllowedMethods().contains(request.getMethod())) {
            outcome = "METHOD_NOT_ALLOWED";
            statusCode = HttpStatus.METHOD_NOT_ALLOWED.value();

            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.ALLOW, String.join(", ", route.getAllowedMethods()));

            return error(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method is not allowed for this route",
                    correlationId, headers);
        }

        // Checking Rate Limiting
        RateLimitResult rateLimit;
        try {
            rateLimit = rateLimitService.check(route, request.getRemoteAddr());
        }
        catch(GatewayPolicyException exception) {
            outcome = exception.getOutcome();
            statusCode = exception.getStatus().value();

            return error(exception.getStatus(), exception.getMessage(), correlationId, null);
        }

        policyHeaders = rateLimitHeaders(rateLimit);

        if(!rateLimit.isAllowed()) {
            rateLimited = true;
            outcome = "RATE_LIMITED";
            statusCode = HttpStatus.TOO_MANY_REQUESTS.value();

            policyHeaders.set(HttpHeaders.RETRY_AFTER,
                    String.valueOf(rateLimit.getRetryAfterSeconds()));

            return error(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded",
                    correlationId, policyHeaders);
        }

        // Idempotency Check
        if(route.isIdempotencyEnabled() && "POST".equals(request.getMethod())) {
            //idempotencyService.
        }

        // TODO Phase 1: forward the request to the target (proxying is not implemented yet).
        outcome = "NOT_IMPLEMENTED";
        statusCode = HttpStatus.NOT_IMPLEMENTED.value();

        return error(HttpStatus.NOT_IMPLEMENTED, "Request forwarding is not implemented yet",
                correlationId, policyHeaders);
    }

    private String correlationId(HttpServletRequest request) {
        String correlationId = request.getHeader("X-Correlation-ID");

        // Only well-formed IDs are reused; anything else (too long, odd characters) is replaced.
        if(correlationId == null || !VALID_CORRELATION_ID.matcher(correlationId).matches()) {
            return UUID.randomUUID().toString();
        }
        return correlationId;
    }

    private HttpHeaders rateLimitHeaders(RateLimitResult result) {
        HttpHeaders headers = new HttpHeaders();
        if(result.getLimit() > 0) {
            headers.set("X-RateLimit-Limit", String.valueOf(result.getLimit()));
            headers.set("X-RateLimit-Remaining", String.valueOf(result.getRemaining()));
        }
        return headers;
    }

    private ResponseEntity<byte[]> error(HttpStatus status,
                                         String message,
                                         String correlationId,
                                         HttpHeaders additionalHeaders) {

        GatewayErrorResponse response = new GatewayErrorResponse(status.value(), message,
                correlationId, LocalDateTime.now());

        HttpHeaders headers = additionalHeaders == null ? new HttpHeaders() : additionalHeaders;

        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Correlation-ID", correlationId);

        return ResponseEntity.status(status).headers(headers)
                .body(objectMapper.writeValueAsString(response).getBytes(StandardCharsets.UTF_8));
    }
}