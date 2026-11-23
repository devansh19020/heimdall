package in.devansh.heimdall.analytics.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
@EnableKafka
public class KafkaConfig {

    /** Declared here too (same shape as the gateway's), so analytics can start first. */
    @Bean
    public NewTopic accessEventTopic(AnalyticsProperties properties) {
        return TopicBuilder.name(properties.getTopic()).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic accessEventDeadLetterTopic(AnalyticsProperties properties) {
        return TopicBuilder.name(properties.getDeadLetterTopic()).partitions(1).replicas(1).build();
    }

    /**
     * A failed batch (MongoDB unavailable) is retried from 1 s up to every 30 s, without limit:
     * stopping would mean skipping events. Bad records never get here; the listener parks them.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(1000L, 2.0);
        backOff.setMaxInterval(30_000L);
        return new DefaultErrorHandler(backOff);
    }
}
