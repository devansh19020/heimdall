package in.devansh.heimdall.gateway.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A tiny HTTP server standing in for a tenant's backend.
 *
 *   /slow/**       waits 2 s, then answers 200
 *   /status/500    answers 500 with a plain-text body
 *   /redirect      answers 302 to http://example.org/
 *   /large         answers 200 with a 4 KB body
 *   anything else  answers 200 with JSON describing the request it received
 *
 * Every response carries X-Upstream-Secret and X-Correlation-ID headers, so tests can check
 * what the gateway relays. {@link #requestCount(String)} tells how often a path was reached.
 */
public final class TestTarget implements AutoCloseable {

    private final HttpServer server;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final Map<String, AtomicInteger> requestCounts = new ConcurrentHashMap<String, AtomicInteger>();

    public TestTarget() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    /** How many requests reached this raw path. */
    public int requestCount(String path) {
        AtomicInteger count = requestCounts.get(path);
        return count == null ? 0 : count.get();
    }

    /** A local port with nothing listening on it. */
    public static int closedPort() throws IOException {
        try(ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try(exchange) {
            byte[] requestBody = exchange.getRequestBody().readAllBytes();
            String path = exchange.getRequestURI().getRawPath();
            requestCounts.computeIfAbsent(path, key -> new AtomicInteger()).incrementAndGet();

            exchange.getResponseHeaders().add("X-Upstream-Secret", "s3cr3t");
            exchange.getResponseHeaders().add("X-Correlation-ID", "target-generated-id");

            if(path.startsWith("/slow")) {
                sleep(2000);
                send(exchange, 200, "text/plain", "finally".getBytes(StandardCharsets.UTF_8));
            }
            else if(path.equals("/status/500")) {
                send(exchange, 500, "text/plain", "target exploded".getBytes(StandardCharsets.UTF_8));
            }
            else if(path.equals("/redirect")) {
                exchange.getResponseHeaders().add("Location", "http://example.org/");
                exchange.sendResponseHeaders(302, -1);
            }
            else if(path.equals("/large")) {
                send(exchange, 200, "text/plain", new byte[4096]);
            }
            else {
                Map<String, Object> echo = new LinkedHashMap<String, Object>();
                Map<String, String> headers = new LinkedHashMap<String, String>();

                for(Map.Entry<String, List<String>> header : exchange.getRequestHeaders().entrySet()) {
                    headers.put(header.getKey().toLowerCase(Locale.ENGLISH), String.join(",", header.getValue()));
                }

                echo.put("method", exchange.getRequestMethod());
                echo.put("path", path);
                echo.put("query", exchange.getRequestURI().getRawQuery());
                echo.put("body", new String(requestBody, StandardCharsets.UTF_8));
                echo.put("headers", headers);

                send(exchange, 200, "application/json", jsonMapper.writeValueAsBytes(echo));
            }
        }
    }

    private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try(OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch(InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
