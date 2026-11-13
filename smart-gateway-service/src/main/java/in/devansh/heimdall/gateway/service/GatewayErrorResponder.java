package in.devansh.heimdall.gateway.service;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import in.devansh.heimdall.gateway.dto.GatewayErrorResponse;

/** Builds the JSON error body the gateway returns when it ends a request itself. */
@Component
public class GatewayErrorResponder {

    private final ObjectMapper objectMapper;

    public GatewayErrorResponder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ResponseEntity<byte[]> error(HttpStatus status, String message, String correlationId,
                                        HttpHeaders additionalHeaders) {

        GatewayErrorResponse response = new GatewayErrorResponse(status.value(), message,
                correlationId, LocalDateTime.now());

        HttpHeaders headers = new HttpHeaders();
        if(additionalHeaders != null) {
            headers.addAll(additionalHeaders);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);

        return ResponseEntity.status(status).headers(headers)
                .body(objectMapper.writeValueAsString(response).getBytes(StandardCharsets.UTF_8));
    }
}
