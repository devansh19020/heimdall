package in.devansh.heimdall.management.validation;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import in.devansh.heimdall.management.dto.requestDto.HeaderRuleRequest;
import in.devansh.heimdall.management.exception.ApiException;

/**
 * Validates tenant header rules so they cannot smuggle requests, spoof client identity or
 * tamper with headers the gateway itself owns.
 *
 * Adding an Authorization header towards the target is allowed on purpose: injecting
 * upstream credentials is a core use of REQUEST/ADD rules.
 */
@Component
public class HeaderRuleValidator {

    /** RFC 9110 field-name token. */
    private static final Pattern HEADER_NAME = Pattern.compile("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$");

    /** Framing and hop-by-hop headers: changing these enables request smuggling. */
    private static final Set<String> HOP_BY_HOP = lowerCaseSet(
            "connection", "content-length", "keep-alive", "proxy-connection", "proxy-authenticate",
            "proxy-authorization", "te", "trailer", "transfer-encoding", "upgrade");

    /** Request headers set by the gateway, or used to identify the client and its key. */
    private static final Set<String> RESERVED_REQUEST = lowerCaseSet(
            "host", "expect", "forwarded", "x-forwarded-for", "x-forwarded-host", "x-forwarded-proto",
            "x-forwarded-port", "x-forwarded-prefix", "x-real-ip", "x-correlation-id", "x-api-key",
            "idempotency-key");

    /** Response headers the gateway sets and clients rely on. */
    private static final Set<String> RESERVED_RESPONSE = lowerCaseSet(
            "x-correlation-id", "retry-after", "idempotent-replayed");

    private static final String RESERVED_RESPONSE_PREFIX = "x-ratelimit-";

    public void validate(List<HeaderRuleRequest> rules) {
        for(HeaderRuleRequest rule : rules) {
            String direction = rule.getDirection().toUpperCase(Locale.ENGLISH);
            String action = rule.getAction().toUpperCase(Locale.ENGLISH);
            String name = rule.getHeaderName().trim();
            String lowerName = name.toLowerCase(Locale.ENGLISH);

            if(!"REQUEST".equals(direction) && !"RESPONSE".equals(direction)) {
                throw invalid("Header direction must be REQUEST or RESPONSE");
            }
            if(!"ADD".equals(action) && !"REMOVE".equals(action)) {
                throw invalid("Header action must be ADD or REMOVE");
            }
            if(!HEADER_NAME.matcher(rule.getHeaderName()).matches()) {
                throw invalid("Header name '" + name + "' contains invalid characters");
            }
            if(HOP_BY_HOP.contains(lowerName)) {
                throw invalid("Header '" + name + "' is managed by the gateway and cannot be changed");
            }
            if("REQUEST".equals(direction) && RESERVED_REQUEST.contains(lowerName)) {
                throw invalid("Request header '" + name + "' is reserved by the gateway");
            }
            if("RESPONSE".equals(direction) && (RESERVED_RESPONSE.contains(lowerName) ||
                    lowerName.startsWith(RESERVED_RESPONSE_PREFIX))) {
                throw invalid("Response header '" + name + "' is reserved by the gateway");
            }
            if("ADD".equals(action)) {
                if(rule.getHeaderValue() == null || rule.getHeaderValue().trim().isEmpty()) {
                    throw invalid("ADD header rules require headerValue");
                }
                if(containsControlCharacters(rule.getHeaderValue())) {
                    throw invalid("Header value for '" + name + "' must not contain control characters");
                }
            }
        }
    }

    /** Rejects CR, LF, NUL and other control characters except horizontal tab. */
    private static boolean containsControlCharacters(String value) {
        for(int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if((c < 0x20 && c != '\t') || c == 0x7f) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> lowerCaseSet(String... values) {
        return Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(values)));
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
