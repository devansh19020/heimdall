package in.devansh.heimdall.analytics.dto.responsedto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

/** One bucket of a time series. Latency fields are null for buckets without requests. */
@Getter
@AllArgsConstructor
public class TimeseriesPoint {

    private Instant bucketStart;
    private long requests;
    private long errors;
    private long serverErrors;
    private Double avgLatencyMs;
    private Double p95LatencyMs;
}
