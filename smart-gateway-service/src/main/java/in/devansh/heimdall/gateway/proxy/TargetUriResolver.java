package in.devansh.heimdall.gateway.proxy;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayException;
import in.devansh.heimdall.gateway.model.CompiledRoute;

/**
 * Works out where a request goes: the part of the path the route's pattern matched with a
 * wildcard or variable is appended to the route's targetPathPrefix, and the query string is kept.
 *
 *   pattern /acme/orders/**, targetBaseUrl http://orders:8080, targetPathPrefix /v1
 *   GET /acme/orders/42?expand=items  ->  http://orders:8080/v1/42?expand=items
 *
 * Paths stay percent-encoded exactly as the client sent them.
 */
@Component
public class TargetUriResolver {

    /** The request path as the client sent it (still percent-encoded), without the context path. */
    public static String requestPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();

        if(contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return uri.isEmpty() ? "/" : uri;
    }

    /**
     * Rejects paths that different servers could interpret differently, so a request cannot
     * escape the route's targetPathPrefix on the target (e.g. /acme/api/..;/admin).
     */
    public static void validatePath(String path) {
        String lower = path.toLowerCase(Locale.ENGLISH);

        if(!path.startsWith("/") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("\\") ||
                lower.contains("%00") || lower.contains(";")) {
            throw malformedPath();
        }

        String[] segments = path.split("/", -1);

        for(int i = 1; i < segments.length; i++) {
            String segment = segments[i].toLowerCase(Locale.ENGLISH).replace("%2e", ".");

            if(".".equals(segment) || "..".equals(segment)) {
                throw malformedPath();
            }
            if(segments[i].isEmpty() && i < segments.length - 1) {
                throw malformedPath(); // "//" inside the path
            }
        }
    }

    public URI resolve(CompiledRoute compiledRoute, String path, String rawQuery) {
        GatewayRoute route = compiledRoute.getGatewayRoute();

        String remainder = compiledRoute.getPathPattern()
                .extractPathWithinPattern(PathContainer.parsePath(path)).value();

        String targetPath = join(route.getTargetPathPrefix(), remainder);
        String base = stripTrailingSlash(route.getTargetBaseUrl());

        String target = base + targetPath + (rawQuery == null ? "" : "?" + rawQuery);

        try {
            return new URI(target);
        }
        catch(URISyntaxException exception) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "Request path or query is not valid",
                    "MALFORMED_REQUEST");
        }
    }

    static String join(String prefix, String remainder) {
        String safePrefix = prefix == null || prefix.isEmpty() ? "/" : prefix;

        if(remainder == null || remainder.isEmpty()) {
            return safePrefix;
        }

        String trimmedRemainder = remainder.startsWith("/") ? remainder.substring(1) : remainder;

        return safePrefix.endsWith("/") ? safePrefix + trimmedRemainder : safePrefix + "/" + trimmedRemainder;
    }

    private static String stripTrailingSlash(String value) {
        String result = value;
        while(result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static GatewayException malformedPath() {
        return new GatewayException(HttpStatus.BAD_REQUEST, "Request path is not allowed", "MALFORMED_REQUEST");
    }
}
