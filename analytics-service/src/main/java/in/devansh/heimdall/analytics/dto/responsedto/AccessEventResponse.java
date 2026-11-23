package in.devansh.heimdall.analytics.dto.responsedto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

import in.devansh.heimdall.analytics.document.AccessEventDocument;

@Getter
@AllArgsConstructor
public class AccessEventResponse {

    private String eventId;
    private Instant timestamp;
    private String correlationId;
    private Long organizationId;
    private String routeId;
    private String method;
    private String path;
    private int status;
    private String outcome;
    private long latencyMs;
    private String apiKeyPrefix;
    private String clientIp;

    public static AccessEventResponse from(AccessEventDocument event) {
        return new AccessEventResponse(event.getId(), event.getTimestamp(), event.getCorrelationId(),
                event.getOrganizationId(), event.getRouteId(), event.getMethod(), event.getPath(), event.getStatus(),
                event.getOutcome(), event.getLatencyMs(), event.getApiKeyPrefix(), event.getClientIp());
    }
}
