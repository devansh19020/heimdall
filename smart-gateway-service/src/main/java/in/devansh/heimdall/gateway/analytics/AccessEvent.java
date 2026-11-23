package in.devansh.heimdall.gateway.analytics;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * One request through the gateway, as published to the access-event topic.
 * The path is sent without its query string, which may carry secrets or personal data.
 */
@Getter
@Setter
@NoArgsConstructor
public class AccessEvent {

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
}
