package in.devansh.heimdall.gateway.analytics;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccessEventPublisherTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
    private final CountDownLatch kafkaStuck = new CountDownLatch(1);
    private AccessEventPublisher publisher;

    @AfterEach
    void close() throws Exception {
        kafkaStuck.countDown();
        publisher.close();
    }

    @Test
    void sendsEventsKeyedByOrganizationWithTheCorrelationIdHeader() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        publisher = new AccessEventPublisher(kafkaTemplate, JsonMapper.builder().build(), "access", 10);

        assertThat(publisher.publish(event("corr-0001"))).isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, timeout(2000)).send(sent.capture());

        ProducerRecord<String, String> record = sent.getValue();
        assertThat(record.topic()).isEqualTo("access");
        assertThat(record.key()).isEqualTo("7");
        assertThat(record.value()).contains("\"routeId\":\"orders\"", "\"status\":200",
                "\"occurredAt\":\"2026-01-01T00:00:00Z\"");
        assertThat(new String(record.headers().lastHeader("X-Correlation-ID").value(), StandardCharsets.UTF_8))
                .isEqualTo("corr-0001");
    }

    @Test
    void neverBlocksRequestsAndDropsWhenTheQueueIsFull() throws Exception {
        // Kafka hangs: the worker gets stuck on its first send.
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            kafkaStuck.await(10, TimeUnit.SECONDS);
            return CompletableFuture.completedFuture(mock(SendResult.class));
        });
        publisher = new AccessEventPublisher(kafkaTemplate, JsonMapper.builder().build(), "access", 2);

        publisher.publish(event("first"));
        verify(kafkaTemplate, timeout(2000)).send(any(ProducerRecord.class)); // worker now stuck

        long startedAt = System.nanoTime();
        int accepted = 0;
        for(int i = 0; i < 100; i++) {
            if(publisher.publish(event("e" + i))) {
                accepted++;
            }
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertThat(accepted).isEqualTo(2);
        assertThat(publisher.getDroppedCount()).isEqualTo(98);
        assertThat(elapsedMs).isLessThan(500);
    }

    @Test
    void sendFailuresAreCountedNotThrown() {
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenThrow(new IllegalStateException("no broker"));
        publisher = new AccessEventPublisher(kafkaTemplate, JsonMapper.builder().build(), "access", 10);

        publisher.publish(event("a"));
        publisher.publish(event("b"));

        verify(kafkaTemplate, timeout(2000).times(2)).send(any(ProducerRecord.class));
        assertThat(publisher.getFailedCount()).isEqualTo(2);
    }

    private static AccessEvent event(String correlationId) {
        AccessEvent event = new AccessEvent();
        event.setEventId(correlationId + "-event");
        event.setOccurredAt(Instant.parse("2026-01-01T00:00:00Z"));
        event.setCorrelationId(correlationId);
        event.setOrganizationId(7L);
        event.setRouteId("orders");
        event.setMethod("GET");
        event.setPath("/acme/orders/1");
        event.setStatus(200);
        event.setOutcome("FORWARDED");
        return event;
    }
}
