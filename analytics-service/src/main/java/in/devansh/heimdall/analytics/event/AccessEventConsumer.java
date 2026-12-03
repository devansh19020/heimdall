package in.devansh.heimdall.analytics.event;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import in.devansh.heimdall.analytics.config.AnalyticsProperties;
import in.devansh.heimdall.analytics.document.AccessEventDocument;
import in.devansh.heimdall.analytics.service.AccessEventStore;

/**
 * Stores the gateway's access events in batches.
 *
 * Events that can't be parsed or are incomplete go to the dead-letter topic with the reason in
 * a header, and never block the rest. If the store fails (MongoDB down), the listener throws and
 * the whole batch is retried with backoff until it succeeds, so events wait in Kafka rather
 * than being lost. Writes are upserts by event id, so retried batches don't double-count.
 */
@Component
public class AccessEventConsumer {

    public static final String REASON_HEADER = "x-dead-letter-reason";

    private static final Logger log = LoggerFactory.getLogger(AccessEventConsumer.class);

    private final ObjectMapper objectMapper;
    private final AccessEventStore store;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AnalyticsProperties properties;
    private final Counter stored;
    private final Counter deadLettered;

    public AccessEventConsumer(ObjectMapper objectMapper, AccessEventStore store,
                               KafkaTemplate<String, String> kafkaTemplate, AnalyticsProperties properties,
                               MeterRegistry meterRegistry) {
        this.stored = Counter.builder("heimdall.analytics.events.stored")
                .description("Access events written to MongoDB (redeliveries included)").register(meterRegistry);
        this.deadLettered = Counter.builder("heimdall.analytics.events.dead_lettered")
                .description("Records sent to the dead-letter topic because they were not valid access events")
                .register(meterRegistry);
        this.objectMapper = objectMapper;
        this.store = store;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
    }

    @KafkaListener(id = "access-events", topics = "${analytics.topic}", batch = "true")
    public void consume(List<ConsumerRecord<String, String>> records) throws Exception {
        List<AccessEventDocument> events = new ArrayList<AccessEventDocument>();
        List<ConsumerRecord<String, String>> rejected = new ArrayList<ConsumerRecord<String, String>>();
        List<String> reasons = new ArrayList<String>();
        Instant receivedAt = Instant.now();

        for(ConsumerRecord<String, String> record : records) {
            String problem;
            AccessEventMessage message = null;

            if(record.value() == null) {
                problem = "empty record";
            }
            else {
                try {
                    message = objectMapper.readValue(record.value(), AccessEventMessage.class);
                    problem = message.problem();
                }
                catch(RuntimeException exception) {
                    problem = "not a readable access event: " + exception.getClass().getSimpleName();
                }
            }

            if(problem == null) {
                events.add(document(message, receivedAt));
            }
            else {
                rejected.add(record);
                reasons.add(problem);
            }
        }

        store.saveAll(events);
        stored.increment(events.size());

        for(int i = 0; i < rejected.size(); i++) {
            deadLetter(rejected.get(i), reasons.get(i));
            deadLettered.increment();
        }
    }

    private void deadLetter(ConsumerRecord<String, String> record, String reason)
            throws InterruptedException, ExecutionException, TimeoutException {
        ProducerRecord<String, String> deadLetter = new ProducerRecord<String, String>(
                properties.getDeadLetterTopic(), null, record.key(), record.value());
        for(Header header : record.headers()) {
            deadLetter.headers().add(header);
        }
        deadLetter.headers().add(REASON_HEADER, reason.getBytes(StandardCharsets.UTF_8));
        deadLetter.headers().add("x-original-position",
                (record.topic() + "-" + record.partition() + "@" + record.offset()).getBytes(StandardCharsets.UTF_8));

        // Wait for it: if the dead letter can't be written, retry the batch rather than drop the record.
        kafkaTemplate.send(deadLetter).get(10, TimeUnit.SECONDS);
        log.warn("Access event at {}-{}@{} sent to {}: {}", record.topic(), record.partition(), record.offset(),
                properties.getDeadLetterTopic(), reason);
    }

    private static AccessEventDocument document(AccessEventMessage message, Instant receivedAt) {
        AccessEventDocument document = new AccessEventDocument();
        document.setId(message.getEventId());
        document.setTimestamp(message.getOccurredAt());
        document.setReceivedAt(receivedAt);
        document.setGatewayInstanceId(message.getGatewayInstanceId());
        document.setCorrelationId(message.getCorrelationId());
        document.setOrganizationId(message.getOrganizationId());
        document.setRouteId(message.getRouteId());
        document.setMethod(message.getMethod());
        document.setPath(message.getPath());
        document.setStatus(message.getStatus());
        document.setOutcome(message.getOutcome());
        document.setLatencyMs(message.getLatencyMs());
        document.setApiKeyPrefix(message.getApiKeyPrefix());
        document.setClientIp(message.getClientIp());
        return document;
    }
}
