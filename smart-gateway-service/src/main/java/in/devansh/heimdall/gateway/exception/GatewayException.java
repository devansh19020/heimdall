package in.devansh.heimdall.gateway.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * A request the gateway ends itself, with the HTTP status to return and an outcome code
 * for logs and access events (e.g. ROUTE_NOT_FOUND, TARGET_TIMEOUT).
 */
@Getter
public class GatewayException extends RuntimeException {

    private final HttpStatus status;
    private final String outcome;

    public GatewayException(HttpStatus status, String message, String outcome) {
        super(message);
        this.status = status;
        this.outcome = outcome;
    }

    public GatewayException(HttpStatus status, String message, String outcome, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.outcome = outcome;
    }
}
