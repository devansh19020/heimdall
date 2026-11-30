package in.devansh.heimdall.management.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorsConfigTest {

    @Test
    void parsesACommaSeparatedListOfOrigins() {
        assertThat(CorsConfig.parseOrigins(" http://localhost:5173, https://admin.example.com ,"))
                .containsExactly("http://localhost:5173", "https://admin.example.com");
    }

    @Test
    void refusesWildcardsAndUrlsWithPaths() {
        assertThatThrownBy(() -> CorsConfig.parseOrigins("*")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CorsConfig.parseOrigins("https://*.example.com")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CorsConfig.parseOrigins("https://admin.example.com/app")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CorsConfig.parseOrigins("localhost:5173")).isInstanceOf(IllegalStateException.class);
    }
}
