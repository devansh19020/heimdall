package in.devansh.heimdall.gateway.service;

import in.devansh.heimdall.gateway.auth.RouteAuthorizer;
import in.devansh.heimdall.gateway.dto.GatewayApiKey;
import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayException;
import in.devansh.heimdall.gateway.filter.CorrelationIdFilter;
import in.devansh.heimdall.gateway.idempotency.IdempotencyDecision;
import in.devansh.heimdall.gateway.idempotency.IdempotencyLock;
import in.devansh.heimdall.gateway.idempotency.IdempotencyService;
import in.devansh.heimdall.gateway.idempotency.StoredResponse;
import in.devansh.heimdall.gateway.filter.GatewayRequestAttributes;
import in.devansh.heimdall.gateway.model.CompiledRoute;
import in.devansh.heimdall.gateway.model.RateLimitResult;
import in.devansh.heimdall.gateway.proxy.HeaderPolicy;
import in.devansh.heimdall.gateway.proxy.ProxyClient;
import in.devansh.heimdall.gateway.proxy.ProxyProperties;
import in.devansh.heimdall.gateway.proxy.RequestBodyReader;
import in.devansh.heimdall.gateway.proxy.TargetAddressPolicy;
import in.devansh.heimdall.gateway.proxy.TargetResponse;
import in.devansh.heimdall.gateway.proxy.TargetUriResolver;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The request pipeline: match a route, check the method, rate limit, then forward to the
 * target with the route's path rewrite, header rules and timeout.
 *
 * Every way a request can end sets an outcome code, which AccessLogFilter logs and Phase 4
 * will publish as an access event.
 */
@Service
public class GatewayService {

    private final RouteRegistry routeRegistry;
    private final RouteAuthorizer routeAuthorizer;
    private final RateLimitService rateLimitService;
    private final IdempotencyService idempotencyService;
    private final GatewayErrorResponder errorResponder;
    private final TargetUriResolver targetUriResolver;
    private final TargetAddressPolicy targetAddressPolicy;
    private final HeaderPolicy headerPolicy;
    private final RequestBodyReader requestBodyReader;
    private final ProxyClient proxyClient;
    private final ProxyProperties proxyProperties;

    public GatewayService(RouteRegistry routeRegistry, RouteAuthorizer routeAuthorizer,
                          RateLimitService rateLimitService, IdempotencyService idempotencyService,
                          GatewayErrorResponder errorResponder, TargetUriResolver targetUriResolver,
                          TargetAddressPolicy targetAddressPolicy, HeaderPolicy headerPolicy,
                          RequestBodyReader requestBodyReader, ProxyClient proxyClient,
                          ProxyProperties proxyProperties) {
        this.routeRegistry = routeRegistry;
        this.routeAuthorizer = routeAuthorizer;
        this.rateLimitService = rateLimitService;
        this.idempotencyService = idempotencyService;
        this.errorResponder = errorResponder;
        this.targetUriResolver = targetUriResolver;
        this.targetAddressPolicy = targetAddressPolicy;
        this.headerPolicy = headerPolicy;
        this.requestBodyReader = requestBodyReader;
        this.proxyClient = proxyClient;
        this.proxyProperties = proxyProperties;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request) {
        String outcome = "GATEWAY_ERROR";
        GatewayRoute route = null;
        HttpHeaders policyHeaders = new HttpHeaders();
        IdempotencyLock idempotencyLock = null;
        boolean forwarded = false;

        String correlationId = CorrelationIdFilter.get(request);

        try {
            String path = TargetUriResolver.requestPath(request);
            TargetUriResolver.validatePath(path);

            Optional<CompiledRoute> matchedRoute = routeRegistry.find(path);

            if(!matchedRoute.isPresent()) {
                outcome = "ROUTE_NOT_FOUND";

                return errorResponder.error(HttpStatus.NOT_FOUND, "No active route matches this request",
                        correlationId, null);
            }

            CompiledRoute compiledRoute = matchedRoute.get();
            route = compiledRoute.getGatewayRoute();

            if(!route.getAllowedMethods().contains(request.getMethod())) {
                outcome = "METHOD_NOT_ALLOWED";

                HttpHeaders headers = new HttpHeaders();
                headers.set(HttpHeaders.ALLOW, String.join(", ", route.getAllowedMethods()));

                return errorResponder.error(HttpStatus.METHOD_NOT_ALLOWED,
                        "HTTP method is not allowed for this route", correlationId, headers);
            }

            GatewayApiKey apiKey = authorize(route, request, policyHeaders);
            if(apiKey != null) {
                request.setAttribute(GatewayRequestAttributes.API_KEY_PREFIX, apiKey.getKeyPrefix());
            }

            // A verified key gets its own bucket; everyone else is limited by IP address.
            String client = apiKey != null ? "key:" + apiKey.getKeyPrefix()
                    : "ip:" + request.getRemoteAddr().replace(':', '_');
            RateLimitResult rateLimit = rateLimitService.check(route, client);

            policyHeaders = rateLimitHeaders(rateLimit);

            if(!rateLimit.isAllowed()) {
                outcome = "RATE_LIMITED";

                policyHeaders.set(HttpHeaders.RETRY_AFTER, String.valueOf(rateLimit.getRetryAfterSeconds()));

                return errorResponder.error(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded",
                        correlationId, policyHeaders);
            }

            byte[] body = requestBodyReader.read(request);

            IdempotencyDecision idempotency = idempotencyService.begin(route, client, request, path, body);
            if(idempotency != null && idempotency.isReplay()) {
                outcome = "IDEMPOTENT_REPLAY";

                return replay(idempotency.getReplay(), policyHeaders);
            }
            idempotencyLock = idempotency == null ? null : idempotency.getLock();

            // Forwarding
            URI target = targetUriResolver.resolve(compiledRoute, path, request.getQueryString());
            targetAddressPolicy.check(target);

            HttpHeaders requestHeaders = headerPolicy.requestHeaders(request, route, correlationId);

            forwarded = true;
            long upstreamStartedAt = System.nanoTime();
            TargetResponse targetResponse;
            try {
                targetResponse = proxyClient.forward(request.getMethod(), target, requestHeaders, body, timeout(route));
            }
            finally {
                request.setAttribute(GatewayRequestAttributes.UPSTREAM_NANOS, System.nanoTime() - upstreamStartedAt);
            }

            HttpHeaders responseHeaders = headerPolicy.responseHeaders(targetResponse.getHeaders(), route);

            if(idempotencyLock != null) {
                idempotencyService.complete(idempotencyLock, targetResponse.getStatus(), responseHeaders,
                        targetResponse.getBody());
                idempotencyLock = null;
            }
            // The gateway's rate-limit headers replace any the target sent.
            policyHeaders.forEach((name, values) -> {
                responseHeaders.remove(name);
                responseHeaders.addAll(name, values);
            });

            outcome = "FORWARDED";

            return ResponseEntity.status(targetResponse.getStatus())
                    .headers(responseHeaders)
                    .body(targetResponse.getBody());
        }
        catch(GatewayException exception) {
            outcome = exception.getOutcome();

            return errorResponder.error(exception.getStatus(), exception.getMessage(),
                    correlationId, policyHeaders);
        }
        finally {
            // Nothing reached the target, so the key can safely be used again. Once a request was
            // sent, its claim is left to expire: the target may or may not have acted on it.
            if(idempotencyLock != null && !forwarded) {
                idempotencyService.release(idempotencyLock);
            }

            request.setAttribute(GatewayRequestAttributes.OUTCOME, outcome);
            if(route != null) {
                request.setAttribute(GatewayRequestAttributes.ROUTE_ID, route.getRouteId());
                request.setAttribute(GatewayRequestAttributes.ORGANIZATION_ID, route.getOrganizationId());
            }
        }
    }

    /** The route's timeout, capped at gateway.proxy.max-response-timeout. */
    private static ResponseEntity<byte[]> replay(StoredResponse stored, HttpHeaders policyHeaders) {
        HttpHeaders headers = new HttpHeaders();
        for(Map.Entry<String, List<String>> header : stored.getHeaders().entrySet()) {
            headers.addAll(header.getKey(), header.getValue());
        }
        policyHeaders.forEach((name, values) -> {
            headers.remove(name);
            headers.addAll(name, values);
        });
        headers.set(IdempotencyService.REPLAYED_HEADER, "true");

        return ResponseEntity.status(stored.getStatus()).headers(headers).body(stored.getBody());
    }

    private GatewayApiKey authorize(GatewayRoute route, HttpServletRequest request, HttpHeaders policyHeaders) {
        try {
            return routeAuthorizer.authorize(route, request);
        }
        catch(GatewayException exception) {
            if(exception.getStatus() == HttpStatus.UNAUTHORIZED) {
                policyHeaders.set(HttpHeaders.WWW_AUTHENTICATE, "ApiKey header=\"X-API-Key\"");
            }
            throw exception;
        }
    }

    private Duration timeout(GatewayRoute route) {
        Duration max = proxyProperties.getMaxResponseTimeout();

        if(route.getResponseTimeoutMs() == null || route.getResponseTimeoutMs() <= 0) {
            return max;
        }

        Duration configured = Duration.ofMillis(route.getResponseTimeoutMs());
        return configured.compareTo(max) > 0 ? max : configured;
    }

    private HttpHeaders rateLimitHeaders(RateLimitResult result) {
        HttpHeaders headers = new HttpHeaders();
        if(result.getLimit() > 0) {
            headers.set("X-RateLimit-Limit", String.valueOf(result.getLimit()));
            headers.set("X-RateLimit-Remaining", String.valueOf(result.getRemaining()));
        }
        return headers;
    }
}
