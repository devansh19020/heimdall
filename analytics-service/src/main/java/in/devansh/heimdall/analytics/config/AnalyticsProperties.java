package in.devansh.heimdall.analytics.config;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** analytics.* settings. */
@Getter
@ConfigurationProperties(prefix = "analytics")
public class AnalyticsProperties {

    /** Topic the gateway publishes access events to. */
    private final String topic;

    /** Where events that can't be parsed or are incomplete are parked for inspection. */
    private final String deadLetterTopic;

    /** How long events are kept; enforced by a TTL index on the event timestamp. */
    private final Duration retention;

    /** Longest time range a single query may cover. */
    private final Duration maxQueryRange;

    public AnalyticsProperties(String topic, String deadLetterTopic, Duration retention, Duration maxQueryRange) {
        if(topic == null || topic.trim().isEmpty() || deadLetterTopic == null || deadLetterTopic.trim().isEmpty()) {
            throw new IllegalStateException("analytics.topic and analytics.dead-letter-topic must be set");
        }
        if(retention == null || retention.compareTo(Duration.ofHours(1)) < 0 ||
                maxQueryRange == null || maxQueryRange.isNegative() || maxQueryRange.isZero()) {
            throw new IllegalStateException("analytics.retention must be at least 1h and max-query-range positive");
        }
        this.topic = topic;
        this.deadLetterTopic = deadLetterTopic;
        this.retention = retention;
        this.maxQueryRange = maxQueryRange;
    }
}
