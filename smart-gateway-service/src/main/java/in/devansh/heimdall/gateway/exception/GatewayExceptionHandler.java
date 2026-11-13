package in.devansh.heimdall.gateway.exception;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import in.devansh.heimdall.gateway.filter.CorrelationIdFilter;
import in.devansh.heimdall.gateway.filter.GatewayRequestAttributes;
import in.devansh.heimdall.gateway.service.GatewayErrorResponder;

/**
 * Last line of defence: anything GatewayService did not turn into a response itself still
 * becomes the gateway's JSON error with the correlation ID, never a stack trace or HTML page.
 */
@RestControllerAdvice
public class GatewayExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayExceptionHandler.class);

    private final GatewayErrorResponder errorResponder;

    public GatewayExceptionHandler(GatewayErrorResponder errorResponder) {
        this.errorResponder = errorResponder;
    }

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<byte[]> handleGatewayException(GatewayException exception, HttpServletRequest request) {
        request.setAttribute(GatewayRequestAttributes.OUTCOME, exception.getOutcome());
        return errorResponder.error(exception.getStatus(), exception.getMessage(),
                CorrelationIdFilter.get(request), null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<byte[]> handleUnexpected(Exception exception, HttpServletRequest request) {
        // Spring MVC's own exceptions already know their status (e.g. 404 for /health/x).
        if(exception instanceof org.springframework.web.ErrorResponse) {
            HttpStatus status = HttpStatus.resolve(
                    ((org.springframework.web.ErrorResponse) exception).getStatusCode().value());

            if(status != null && !status.is5xxServerError()) {
                return errorResponder.error(status, status.getReasonPhrase(), CorrelationIdFilter.get(request), null);
            }
        }

        log.error("Unexpected gateway error", exception);
        request.setAttribute(GatewayRequestAttributes.OUTCOME, "GATEWAY_ERROR");

        return errorResponder.error(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected gateway error",
                CorrelationIdFilter.get(request), null);
    }
}
