package in.devansh.heimdall.management.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Map;

import in.devansh.heimdall.management.exception.ApiException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TargetUrlValidatorTest {

    private final Map<String, String> dns = new HashMap<String, String>();

    private final TargetUrlValidator validator = new TargetUrlValidator("localhost:9000", host -> {
        String address = dns.get(host);
        if(address != null) {
            return new InetAddress[] {InetAddress.getByName(address)};
        }
        // IP literals resolve without a network lookup.
        if(host.matches("[0-9.]+") || host.contains(":")) {
            return new InetAddress[] {InetAddress.getByName(host)};
        }
        throw new UnknownHostException(host);
    });

    @Test
    void acceptsPublicTargets() {
        dns.put("api.example.com", "93.184.215.14");

        assertThatCode(() -> validator.validate("https://api.example.com")).doesNotThrowAnyException();
        assertThatCode(() -> validator.validate("http://93.184.215.14:8080/v1")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:8081",            // management API
            "http://localhost:6379",            // not on the allow-list for this port
            "http://169.254.169.254/latest",    // cloud metadata
            "http://10.0.0.5",
            "http://172.16.3.4",
            "http://192.168.1.10",
            "http://100.64.0.1",                // carrier-grade NAT
            "http://0.0.0.0",
            "http://[::1]:8081",
            "http://[fd00::1]",                 // IPv6 unique local
            "http://[::ffff:127.0.0.1]",        // IPv4-mapped loopback
            "http://[64:ff9b::a00:1]",          // NAT64 of 10.0.0.1
            "http://2130706433",                // 127.0.0.1 written as one number
            "http://internal.example.com"       // resolves to a private address
    })
    void rejectsPrivateLoopbackAndReservedTargets(String url) {
        dns.put("localhost", "127.0.0.1");
        dns.put("internal.example.com", "10.1.2.3");
        dns.put("2130706433", "127.0.0.1");

        assertThatThrownBy(() -> validator.validate(url)).isInstanceOf(ApiException.class);
    }

    @Test
    void allowListPermitsExactHostAndPortOnly() {
        assertThatCode(() -> validator.validate("http://localhost:9000")).doesNotThrowAnyException();

        dns.put("localhost", "127.0.0.1");
        assertThatThrownBy(() -> validator.validate("http://localhost:9001"))
                .isInstanceOf(ApiException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ftp://example.com",
            "file:///etc/passwd",
            "not a url",
            "http://user:secret@example.com",
            "http://example.com/?redirect=x",
            "http:///no-host"
    })
    void rejectsMalformedOrUnsafeUrls(String url) {
        dns.put("example.com", "93.184.215.14");

        assertThatThrownBy(() -> validator.validate(url)).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsUnresolvableHosts() {
        assertThatThrownBy(() -> validator.validate("https://does-not-exist.invalid"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("could not be resolved");
    }

    @Test
    void rejectsMalformedAllowListEntries() {
        assertThatThrownBy(() -> new TargetUrlValidator("localhost", host -> new InetAddress[0]))
                .isInstanceOf(IllegalStateException.class);
    }
}
