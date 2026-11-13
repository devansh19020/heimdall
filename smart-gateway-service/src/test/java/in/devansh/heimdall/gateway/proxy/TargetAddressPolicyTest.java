package in.devansh.heimdall.gateway.proxy;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import in.devansh.heimdall.gateway.exception.GatewayException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TargetAddressPolicyTest {

    private final Map<String, String> dns = new HashMap<String, String>();
    private final AtomicInteger lookups = new AtomicInteger();
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");

    private final TargetAddressPolicy policy = new TargetAddressPolicy(
            new ProxyProperties(Duration.ofSeconds(2), Duration.ofSeconds(60), 1024, 1024,
                    Duration.ofSeconds(30), "localhost:9000"),
            host -> {
                lookups.incrementAndGet();
                String address = dns.get(host);
                if(address == null) {
                    throw new UnknownHostException(host);
                }
                return new InetAddress[] {InetAddress.getByName(address)};
            },
            new Clock() {
                @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(java.time.ZoneId zone) { return this; }
                @Override public Instant instant() { return now; }
            });

    @Test
    void allowsPublicTargetsAndAllowListedHostPorts() {
        dns.put("api.example.com", "93.184.215.14");

        assertThatCode(() -> policy.check(URI.create("https://api.example.com/v1"))).doesNotThrowAnyException();
        assertThatCode(() -> policy.check(URI.create("http://localhost:9000/x"))).doesNotThrowAnyException();
    }

    @Test
    void blocksPrivateLoopbackMetadataAndUnresolvableTargets() {
        dns.put("localhost", "127.0.0.1");
        dns.put("metadata", "169.254.169.254");
        dns.put("internal", "10.0.0.8");

        for(String target : new String[] {"http://localhost:8081", "http://metadata/latest",
                "http://internal", "http://unknown.invalid"}) {
            assertThatThrownBy(() -> policy.check(URI.create(target)))
                    .isInstanceOf(GatewayException.class)
                    .satisfies(e -> assertThat(((GatewayException) e).getOutcome()).isEqualTo("TARGET_BLOCKED"));
        }
    }

    @Test
    void decisionIsCachedThenRecheckedSoRebindingIsCaughtAfterTheTtl() {
        dns.put("rebind.example.com", "93.184.215.14");
        policy.check(URI.create("http://rebind.example.com"));
        policy.check(URI.create("http://rebind.example.com"));
        assertThat(lookups.get()).isEqualTo(1);

        dns.put("rebind.example.com", "127.0.0.1");
        now = now.plusSeconds(31);

        assertThatThrownBy(() -> policy.check(URI.create("http://rebind.example.com")))
                .isInstanceOf(GatewayException.class);
        assertThat(lookups.get()).isEqualTo(2);
    }
}
