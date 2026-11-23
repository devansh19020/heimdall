package in.devansh.heimdall.analytics.dto.responsedto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class RouteUsageResponse {

    private Long organizationId;
    private String routeId;
    private long requests;
    private long errors;
    private Double avgLatencyMs;
    private Double p95LatencyMs;
}
