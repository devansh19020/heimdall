package in.devansh.heimdall.gateway.exception;

import org.springframework.http.HttpStatus;

/** A gateway policy (rate limiting, idempotency, authorization) stopped the request. */
public class GatewayPolicyException extends GatewayException {

    public GatewayPolicyException(HttpStatus status, String message, String outcome) {
        super(status, message, outcome);
    }
}
