package in.devansh.heimdall.analytics.service;

import java.time.Duration;

/** Bucket sizes for time series, matching MongoDB's $dateTrunc units (UTC). */
public enum TimeInterval {

    MINUTE("minute", 1, Duration.ofMinutes(1)),
    FIVE_MINUTES("minute", 5, Duration.ofMinutes(5)),
    HOUR("hour", 1, Duration.ofHours(1)),
    DAY("day", 1, Duration.ofDays(1));

    private final String unit;
    private final int binSize;
    private final Duration duration;

    TimeInterval(String unit, int binSize, Duration duration) {
        this.unit = unit;
        this.binSize = binSize;
        this.duration = duration;
    }

    public String getUnit() {
        return unit;
    }

    public int getBinSize() {
        return binSize;
    }

    public Duration getDuration() {
        return duration;
    }
}
