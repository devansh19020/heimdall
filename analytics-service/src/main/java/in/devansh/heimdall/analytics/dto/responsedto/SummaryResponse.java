package in.devansh.heimdall.analytics.dto.responsedto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

/**
 * Traffic over a time range. errorRate is the share of responses with status 400 or above.
 * Latency percentiles are MongoDB's approximate $percentile, in milliseconds.
 */
@Getter
@AllArgsConstructor
public class SummaryResponse {

    private Instant from;
    private Instant to;
    private Long organizationId;
    private String routeId;
    private long totalRequests;
    private long forwarded;
    private long clientErrors;
    private long serverErrors;
    private long rateLimited;
    private long idempotentReplays;
    private double errorRate;
    private Double avgLatencyMs;
    private Double p50LatencyMs;
    private Double p95LatencyMs;
    private Double p99LatencyMs;
    private Long maxLatencyMs;
}
