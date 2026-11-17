package in.devansh.heimdall.gateway.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import in.devansh.heimdall.gateway.dto.GatewayApiKey;
import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayPolicyException;

/**
 * Enforces a route's auth mode. Routes with mode {@code API_KEY} need an active key of the
 * route's own organization in {@code X-API-Key}, carrying every scope the route requires.
 */
@Component
public class RouteAuthorizer {

    public static final String API_KEY_HEADER = "X-API-Key";

    /** hk_ + 12-character prefix + _ + 40-character secret, as API Management issues them. */
    private static final Pattern KEY_FORMAT = Pattern.compile("^hk_([A-Za-z0-9]{12})_[A-Za-z0-9]{40}$");

    private final ApiKeyRegistry apiKeyRegistry;
    private final Clock clock;

    @Autowired
    public RouteAuthorizer(ApiKeyRegistry apiKeyRegistry) {
        this(apiKeyRegistry, Clock.systemUTC());
    }

    RouteAuthorizer(ApiKeyRegistry apiKeyRegistry, Clock clock) {
        this.apiKeyRegistry = apiKeyRegistry;
        this.clock = clock;
    }

    /**
     * @return the verified key, or null when the route is open. Keys sent to open routes are
     *         ignored, not verified, so they can't be used to pick a rate-limit bucket.
     * @throws GatewayPolicyException 401 when the key is missing, malformed, unknown or expired;
     *         403 when it belongs to another organization or lacks a required scope
     */
    public GatewayApiKey authorize(GatewayRoute route, HttpServletRequest request) {
        if(!"API_KEY".equals(route.getAuthMode())) {
            return null;
        }

        List<String> values = Collections.list(headerValues(request));
        if(values.isEmpty()) {
            throw unauthorized("An API key is required in the X-API-Key header", "API_KEY_MISSING");
        }
        if(values.size() > 1) {
            throw unauthorized("Send exactly one X-API-Key header", "API_KEY_INVALID");
        }

        String presented = values.get(0).trim();
        Matcher matcher = KEY_FORMAT.matcher(presented);
        if(!matcher.matches()) {
            throw unauthorized("The API key is invalid", "API_KEY_INVALID");
        }

        GatewayApiKey apiKey = apiKeyRegistry.find(matcher.group(1));
        if(apiKey == null || !hashMatches(presented, apiKey.getKeyHash())) {
            throw unauthorized("The API key is invalid", "API_KEY_INVALID");
        }

        if(apiKey.getExpiresAt() != null && !apiKey.getExpiresAt().isAfter(clock.instant())) {
            throw unauthorized("The API key has expired", "API_KEY_EXPIRED");
        }

        if(!apiKey.getOrganizationId().equals(route.getOrganizationId())
                || !apiKey.getScopes().containsAll(route.getRequiredScopes())) {
            throw new GatewayPolicyException(HttpStatus.FORBIDDEN,
                    "The API key is not allowed to call this route", "API_KEY_FORBIDDEN");
        }

        return apiKey;
    }

    private static Enumeration<String> headerValues(HttpServletRequest request) {
        Enumeration<String> values = request.getHeaders(API_KEY_HEADER);
        return values == null ? Collections.<String>emptyEnumeration() : values;
    }

    /** Compares SHA-256 digests in constant time. */
    private static boolean hashMatches(String presented, String expectedHex) {
        byte[] expected;
        try {
            expected = HexFormat.of().parseHex(expectedHex);
        }
        catch(IllegalArgumentException exception) {
            return false;
        }
        return MessageDigest.isEqual(sha256(presented), expected);
    }

    static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        }
        catch(NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static GatewayPolicyException unauthorized(String message, String outcome) {
        return new GatewayPolicyException(HttpStatus.UNAUTHORIZED, message, outcome);
    }
}
