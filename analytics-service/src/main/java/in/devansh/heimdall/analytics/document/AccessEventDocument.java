package in.devansh.heimdall.analytics.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * One gateway request. The gateway's eventId is the document id, so a redelivered event
 * overwrites itself instead of being counted twice.
 */
@Document(collection = AccessEventDocument.COLLECTION)
@Getter
@Setter
@NoArgsConstructor
public class AccessEventDocument {

    public static final String COLLECTION = "access_events";

    @Id
    private String id;

    /** When the gateway finished the request. Also drives the retention TTL. */
    private Instant timestamp;

    private Instant receivedAt;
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
