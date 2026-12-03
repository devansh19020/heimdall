package in.devansh.heimdall.e2e;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** The admin console image: the built app behind nginx, with its security headers and SPA routing. */
@Testcontainers(disabledWithoutDocker = true)
class AdminUiImageTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static GenericContainer<?> ui;

    @BeforeAll
    static void start() {
        Platform.requireImage("ui");
        ui = new GenericContainer<>(DockerImageName.parse(Platform.image("ui")))
                .withExposedPorts(8080)
                .waitingFor(Wait.forHttp("/").forPort(8080));
        ui.start();
    }

    @AfterAll
    static void stop() {
        ui.stop();
    }

    @Test
    void servesTheAppWithItsContentSecurityPolicyAndHardeningHeaders() throws Exception {
        HttpResponse<String> page = get("/");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("<meta http-equiv=\"Content-Security-Policy\"")
                .contains("connect-src 'self' http://localhost:8081 http://localhost:8082");
        assertThat(page.headers().firstValue("Content-Security-Policy")).hasValue("frame-ancestors 'none'");
        assertThat(page.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(page.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
        assertThat(page.headers().firstValue("Cache-Control")).hasValue("no-cache");
        assertThat(page.headers().firstValue("Server")).hasValueSatisfying(server -> assertThat(server).isEqualTo("nginx"));
    }

    @Test
    void clientSideRoutesServeTheAppButMissingAssetsAre404() throws Exception {
        HttpResponse<String> deepLink = get("/routes/new");
        assertThat(deepLink.statusCode()).isEqualTo(200);
        assertThat(deepLink.body()).contains("<div id=\"root\">");

        assertThat(get("/assets/does-not-exist.js").statusCode()).isEqualTo(404);
    }

    private static HttpResponse<String> get(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://" + ui.getHost() + ":" + ui.getMappedPort(8080) + path))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
