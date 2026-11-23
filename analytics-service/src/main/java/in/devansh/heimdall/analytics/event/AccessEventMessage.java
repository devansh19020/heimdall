package in.devansh.heimdall.analytics.event;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** An access event as the gateway publishes it. Unknown fields are ignored. */
@Getter
@Setter
@NoArgsConstructor
public class AccessEventMessage {

    private String eventId;
    private Instant occurredAt;
    private String gatewayInstanceId;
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

    /** Null when the event is usable, otherwise why it isn't. */
    public String problem() {
        if(eventId == null || eventId.trim().isEmpty() || eventId.length() > 64) {
            return "eventId is missing or longer than 64 characters";
        }
        if(occurredAt == null) {
            return "occurredAt is missing";
        }
        if(organizationId == null || routeId == null || method == null) {
            return "organizationId, routeId and method are required";
        }
        if(status < 100 || status > 599) {
            return "status is not an HTTP status";
        }
        return null;
    }
}
