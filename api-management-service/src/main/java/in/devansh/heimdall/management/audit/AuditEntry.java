package in.devansh.heimdall.management.audit;

import lombok.Getter;
import lombok.Setter;

/** An audit record before it is stored. */
@Getter
@Setter
public class AuditEntry {

    public static final String SUCCESS = "SUCCESS";
    public static final String FAILURE = "FAILURE";

    private Long organizationId;
    private String actor;
    private String action;
    private String resourceType;
    private String resourceId;
    private String correlationId;
    private long durationMs;
    private String result;
    private String details;
}
