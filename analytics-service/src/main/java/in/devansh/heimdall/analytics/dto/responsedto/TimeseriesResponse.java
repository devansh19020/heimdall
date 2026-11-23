package in.devansh.heimdall.analytics.dto.responsedto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;
import java.util.List;

/** Every bucket in the range, empty ones included, oldest first. */
@Getter
@AllArgsConstructor
public class TimeseriesResponse {

    private Instant from;
    private Instant to;
    private String interval;
    private List<TimeseriesPoint> points;
}
