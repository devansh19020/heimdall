package in.devansh.heimdall.gateway.proxy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.util.pattern.PathPatternParser;

import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayException;
import in.devansh.heimdall.gateway.model.CompiledRoute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TargetUriResolverTest {

    private final TargetUriResolver resolver = new TargetUriResolver();

    @ParameterizedTest
    @CsvSource({
            // pattern,            base URL,                prefix, request path,           query,          expected target
            "/acme/orders/**,      http://orders:8080,      /v1,    /acme/orders/42,        expand=items,   http://orders:8080/v1/42?expand=items",
            "/acme/orders/**,      http://orders:8080/,     /,      /acme/orders/42/items,  ,               http://orders:8080/42/items",
            "/acme/orders/**,      http://orders:8080,      /v1/,   /acme/orders,           ,               http://orders:8080/v1/",
            "/acme/orders/**,      https://api.example.com/base, /v1, /acme/orders/a%20b,   q=%C3%A9,       https://api.example.com/base/v1/a%20b?q=%C3%A9",
            "/acme/orders/{id},    http://orders:8080,      /orders, /acme/orders/42,       ,               http://orders:8080/orders/42",
            "/acme/health,         http://svc:9000,         /ping,  /acme/health,           ,               http://svc:9000/ping"
    })
    void rewritesPathAndKeepsQuery(String pattern, String baseUrl, String prefix, String requestPath,
                                   String query, String expected) {
        GatewayRoute route = new GatewayRoute();
        route.setPathPattern(pattern);
        route.setTargetBaseUrl(baseUrl);
        route.setTargetPathPrefix(prefix);

        CompiledRoute compiled = new CompiledRoute(route, new PathPatternParser().parse(pattern), null);

        assertThat(resolver.resolve(compiled, requestPath, query).toString()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/acme/orders/../admin",
            "/acme/orders/./x",
            "/acme/orders/%2e%2e/admin",
            "/acme/orders/.%2E/admin",
            "/acme/orders/..;/admin",
            "/acme/orders;jsessionid=1",
            "/acme/orders/a%2Fb",
            "/acme/orders/a%5cb",
            "/acme//orders",
            "/acme/orders/%00",
            "acme/orders"
    })
    void rejectsAmbiguousPaths(String path) {
        assertThatThrownBy(() -> TargetUriResolver.validatePath(path))
                .isInstanceOf(GatewayException.class)
                .hasMessageContaining("not allowed");
    }

    @Test
    void acceptsOrdinaryPaths() {
        assertThatCode(() -> TargetUriResolver.validatePath("/acme/orders/42")).doesNotThrowAnyException();
        assertThatCode(() -> TargetUriResolver.validatePath("/acme/orders/")).doesNotThrowAnyException();
        assertThatCode(() -> TargetUriResolver.validatePath("/acme/files/report.v2.pdf")).doesNotThrowAnyException();
        assertThatCode(() -> TargetUriResolver.validatePath("/acme/a%20b")).doesNotThrowAnyException();
    }
}
