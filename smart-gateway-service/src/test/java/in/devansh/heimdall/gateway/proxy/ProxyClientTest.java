package in.devansh.heimdall.gateway.proxy;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import in.devansh.heimdall.gateway.exception.GatewayException;
import in.devansh.heimdall.gateway.support.TestTarget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProxyClientTest {

    private static TestTarget target;

    private final ProxyClient client = new ProxyClient(new ProxyProperties(Duration.ofSeconds(2),
            Duration.ofSeconds(60), 1024, 1024, Duration.ofSeconds(30), ""));

    @BeforeAll
    static void startTarget() throws Exception {
        target = new TestTarget();
    }

    @AfterAll
    static void stopTarget() {
        target.close();
    }

    @Test
    void forwardsMethodHeadersAndBody() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-Test", "one");
        headers.add("Content-Type", "text/plain");

        TargetResponse response = client.forward("POST", URI.create(target.baseUrl() + "/echo?q=1"),
                headers, "hello".getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(2));

        String body = new String(response.getBody(), StandardCharsets.UTF_8);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(body).contains("\"method\":\"POST\"", "\"path\":\"/echo\"", "\"query\":\"q=1\"",
                "\"body\":\"hello\"", "\"x-test\":\"one\"");
        assertThat(response.getHeaders().firstValue("X-Upstream-Secret")).contains("s3cr3t");
    }

    @Test
    void doesNotFollowRedirects() {
        TargetResponse response = client.forward("GET", URI.create(target.baseUrl() + "/redirect"),
                new HttpHeaders(), new byte[0], Duration.ofSeconds(2));

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getHeaders().firstValue("Location")).contains("http://example.org/");
    }

    @Test
    void slowTargetTimesOutWith504() {
        assertGatewayError(() -> client.forward("GET", URI.create(target.baseUrl() + "/slow"),
                new HttpHeaders(), new byte[0], Duration.ofMillis(200)), 504, "TARGET_TIMEOUT");
    }

    @Test
    void unreachableTargetIs502() throws Exception {
        URI closed = URI.create("http://127.0.0.1:" + TestTarget.closedPort() + "/");

        assertGatewayError(() -> client.forward("GET", closed, new HttpHeaders(), new byte[0],
                Duration.ofSeconds(2)), 502, "TARGET_UNAVAILABLE");
    }

    @Test
    void oversizedTargetResponseIs502() {
        assertGatewayError(() -> client.forward("GET", URI.create(target.baseUrl() + "/large"),
                new HttpHeaders(), new byte[0], Duration.ofSeconds(2)), 502, "TARGET_RESPONSE_TOO_LARGE");
    }

    private static void assertGatewayError(Runnable call, int status, String outcome) {
        assertThatThrownBy(call::run)
                .isInstanceOf(GatewayException.class)
                .satisfies(e -> {
                    assertThat(((GatewayException) e).getStatus().value()).isEqualTo(status);
                    assertThat(((GatewayException) e).getOutcome()).isEqualTo(outcome);
                });
    }
}
