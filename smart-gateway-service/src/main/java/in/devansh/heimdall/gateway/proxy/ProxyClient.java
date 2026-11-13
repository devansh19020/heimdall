package in.devansh.heimdall.gateway.proxy;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.devansh.heimdall.gateway.exception.GatewayException;

/**
 * Sends a request to a route's target and reads the answer.
 *
 * Uses HTTP/1.1 (no h2c upgrade attempts against plain-HTTP targets) and never follows
 * redirects: a 3xx from the target goes back to the client unchanged, so a target cannot
 * bounce the gateway to an internal address.
 *
 * The timeout covers the time until the target's response headers arrive.
 */
@Component
public class ProxyClient {

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient httpClient;
    private final ProxyProperties properties;

    public ProxyClient(ProxyProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(properties.getConnectTimeout())
                .executor(executor)
                .build();
    }

    public TargetResponse forward(String method, URI target, HttpHeaders headers, byte[] body, Duration timeout) {
        HttpRequest request = buildRequest(method, target, headers, body, timeout);

        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        }
        catch(HttpTimeoutException exception) {
            throw new GatewayException(HttpStatus.GATEWAY_TIMEOUT, "The target did not respond in time",
                    "TARGET_TIMEOUT", exception);
        }
        catch(IOException exception) {
            throw unavailable(exception);
        }
        catch(InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable(exception);
        }

        return new TargetResponse(response.statusCode(), response.headers(), readBody(response.body()));
    }

    private HttpRequest buildRequest(String method, URI target, HttpHeaders headers, byte[] body, Duration timeout) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                    .timeout(timeout)
                    .method(method, body.length == 0 ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofByteArray(body));

            headers.forEach((name, values) -> {
                for(String value : values) {
                    builder.header(name, value);
                }
            });

            return builder.build();
        }
        catch(IllegalArgumentException exception) {
            // The JDK client rejects header names or values it considers invalid.
            throw new GatewayException(HttpStatus.BAD_REQUEST, "The request contains a header that cannot be forwarded",
                    "MALFORMED_REQUEST", exception);
        }
    }

    private byte[] readBody(InputStream stream) {
        long limit = properties.getMaxResponseBytes();

        try(InputStream body = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;

            while((read = body.read(buffer)) != -1) {
                total += read;
                if(total > limit) {
                    throw new GatewayException(HttpStatus.BAD_GATEWAY, "The target's response is too large",
                            "TARGET_RESPONSE_TOO_LARGE");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
        catch(IOException exception) {
            throw unavailable(exception);
        }
    }

    private static GatewayException unavailable(Exception cause) {
        return new GatewayException(HttpStatus.BAD_GATEWAY, "The target could not be reached",
                "TARGET_UNAVAILABLE", cause);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
