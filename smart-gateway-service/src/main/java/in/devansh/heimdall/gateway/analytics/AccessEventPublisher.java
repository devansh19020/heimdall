package in.devansh.heimdall.gateway.analytics;

import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import in.devansh.heimdall.gateway.proxy.HeaderPolicy;

/**
 * Sends access events to Kafka off the request path.
 *
 * Requests only {@link #publish} into a bounded in-memory queue, which never blocks: when the
 * queue is full (Kafka slow or down for long), events are dropped and counted rather than
 * slowing traffic. One worker thread drains the queue into the Kafka producer, keyed by
 * organization, with the correlation ID as a record header. Analytics is best effort by design.
 */
@Component
public class AccessEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(AccessEventPublisher.class);
    private static final long DROP_LOG_INTERVAL_MS = 10_000;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final BlockingQueue<AccessEvent> queue;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong lastDropLogAt = new AtomicLong();
    private final Thread worker;
    private volatile boolean running = true;

    public AccessEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper,
                                @Value("${gateway.access-events.topic}") String topic,
                                @Value("${gateway.access-events.queue-capacity}") int queueCapacity) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
        this.queue = new ArrayBlockingQueue<AccessEvent>(queueCapacity);
        this.worker = new Thread(this::drain, "access-event-publisher");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    /** Never blocks. Returns false when the event was dropped because the queue is full. */
    public boolean publish(AccessEvent event) {
        if(queue.offer(event)) {
            return true;
        }

        long total = dropped.incrementAndGet();
        long now = System.currentTimeMillis();
        long last = lastDropLogAt.get();
        if(now - last >= DROP_LOG_INTERVAL_MS && lastDropLogAt.compareAndSet(last, now)) {
            log.warn("Access-event queue is full; {} events dropped so far", total);
        }
        return false;
    }

    public long getDroppedCount() {
        return dropped.get();
    }

    public long getFailedCount() {
        return failed.get();
    }

    public int getQueuedCount() {
        return queue.size();
    }

    private void drain() {
        while(running || !queue.isEmpty()) {
            AccessEvent event;
            try {
                event = queue.poll(500, TimeUnit.MILLISECONDS);
            }
            catch(InterruptedException exception) {
                if(!running) {
                    // Shutting down: send what is left without waiting.
                    event = queue.poll();
                }
                else {
                    continue;
                }
            }
            if(event != null) {
                send(event);
            }
        }
    }

    private void send(AccessEvent event) {
        try {
            ProducerRecord<String, String> record = new ProducerRecord<String, String>(topic, null,
                    String.valueOf(event.getOrganizationId()), objectMapper.writeValueAsString(event));
            if(event.getCorrelationId() != null) {
                record.headers().add(HeaderPolicy.CORRELATION_ID,
                        event.getCorrelationId().getBytes(StandardCharsets.UTF_8));
            }

            kafkaTemplate.send(record).whenComplete((result, exception) -> {
                if(exception != null) {
                    failed.incrementAndGet();
                    log.debug("Access event {} not delivered: {}", event.getEventId(), exception.getMessage());
                }
            });
        }
        catch(RuntimeException exception) {
            // e.g. metadata unavailable after max.block.ms: count it and keep draining.
            failed.incrementAndGet();
            log.debug("Access event {} not sent: {}", event.getEventId(), exception.getMessage());
        }
    }

    @PreDestroy
    public void close() throws InterruptedException {
        running = false;
        worker.interrupt();
        worker.join(5000);
        kafkaTemplate.flush();
    }
}
