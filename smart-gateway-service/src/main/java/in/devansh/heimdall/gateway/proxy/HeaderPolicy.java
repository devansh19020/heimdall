package in.devansh.heimdall.gateway.proxy;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.dto.HeaderRule;

/**
 * Decides which headers cross the gateway in each direction and applies the route's
 * header rules.
 *
 * Towards the target: hop-by-hop headers, the client's own forwarding headers (which could
 * be spoofed) and the gateway's credential header are dropped; REQUEST rules are applied;
 * then the gateway sets X-Forwarded-* and X-Correlation-ID. The client's Authorization header
 * is passed through, since it usually belongs to the tenant's own API (a REMOVE rule drops it).
 *
 * Towards the client: hop-by-hop headers, Content-Length and the target's X-Correlation-ID are
 * dropped, then RESPONSE rules are applied.
 */
@Component
public class HeaderPolicy {

    public static final String CORRELATION_ID = "X-Correlation-ID";

    /** RFC 9110 section 7.6.1, plus the non-standard Proxy-Connection. */
    private static final Set<String> HOP_BY_HOP = lowerCaseSet(
            "connection", "keep-alive", "proxy-connection", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade");

    /** Request headers the gateway sets itself or must not forward. */
    private static final Set<String> NOT_FORWARDED = lowerCaseSet(
            "host", "content-length", "expect", "forwarded", "x-forwarded-for", "x-forwarded-host",
            "x-forwarded-proto", "x-forwarded-port", "x-forwarded-prefix", "x-real-ip",
            "x-correlation-id", "x-api-key");

    /** Response headers the servlet container or the gateway sets itself. */
    private static final Set<String> NOT_RELAYED = lowerCaseSet("content-length", "x-correlation-id");

    public HttpHeaders requestHeaders(HttpServletRequest request, GatewayRoute route, String correlationId) {
        Set<String> connectionTokens = connectionTokens(request.getHeaders(HttpHeaders.CONNECTION));
        HttpHeaders headers = new HttpHeaders();

        Enumeration<String> names = request.getHeaderNames();
        while(names.hasMoreElements()) {
            String name = names.nextElement();
            String lower = name.toLowerCase(Locale.ENGLISH);

            if(HOP_BY_HOP.contains(lower) || NOT_FORWARDED.contains(lower) || connectionTokens.contains(lower)) {
                continue;
            }

            Enumeration<String> values = request.getHeaders(name);
            while(values.hasMoreElements()) {
                headers.add(name, values.nextElement());
            }
        }

        applyRules(headers, route.getHeaderRules(), "REQUEST");

        headers.set("X-Forwarded-For", request.getRemoteAddr());
        headers.set("X-Forwarded-Proto", request.getScheme());
        if(request.getHeader(HttpHeaders.HOST) != null) {
            headers.set("X-Forwarded-Host", request.getHeader(HttpHeaders.HOST));
        }
        headers.set(CORRELATION_ID, correlationId);

        return headers;
    }

    public HttpHeaders responseHeaders(java.net.http.HttpHeaders targetHeaders, GatewayRoute route) {
        Set<String> connectionTokens = connectionTokens(
                Collections.enumeration(targetHeaders.allValues(HttpHeaders.CONNECTION)));
        HttpHeaders headers = new HttpHeaders();

        targetHeaders.map().forEach((name, values) -> {
            String lower = name.toLowerCase(Locale.ENGLISH);

            if(lower.startsWith(":") || HOP_BY_HOP.contains(lower) || NOT_RELAYED.contains(lower) ||
                    connectionTokens.contains(lower)) {
                return;
            }
            headers.addAll(name, values);
        });

        applyRules(headers, route.getHeaderRules(), "RESPONSE");

        return headers;
    }

    private void applyRules(HttpHeaders headers, List<HeaderRule> rules, String direction) {
        if(rules == null) {
            return;
        }

        for(HeaderRule rule : rules) {
            if(!direction.equalsIgnoreCase(rule.getDirection())) {
                continue;
            }
            if("REMOVE".equalsIgnoreCase(rule.getAction())) {
                headers.remove(rule.getHeaderName());
            }
            else if("ADD".equalsIgnoreCase(rule.getAction())) {
                // Replaces any client-sent value, so injected upstream credentials can't be overridden.
                headers.set(rule.getHeaderName(), rule.getHeaderValue());
            }
        }
    }

    /** Headers named in Connection are hop-by-hop for this message only (RFC 9110 section 7.6.1). */
    private static Set<String> connectionTokens(Enumeration<String> connectionValues) {
        Set<String> tokens = new HashSet<String>();

        while(connectionValues != null && connectionValues.hasMoreElements()) {
            for(String token : connectionValues.nextElement().split(",")) {
                String trimmed = token.trim().toLowerCase(Locale.ENGLISH);
                if(!trimmed.isEmpty()) {
                    tokens.add(trimmed);
                }
            }
        }
        return tokens;
    }

    private static Set<String> lowerCaseSet(String... values) {
        return Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(values)));
    }
}
