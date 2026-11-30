package in.devansh.heimdall.management.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PathPatternNormalizationTest {

    @Test
    void variableNamesDoNotMatter() {
        assertThat(RouteService.normalizePathPattern("/o/items/{id}"))
                .isEqualTo(RouteService.normalizePathPattern("/o/items/{key}"));
        assertThat(RouteService.normalizePathPattern("/o/{*rest}"))
                .isEqualTo(RouteService.normalizePathPattern("/o/{*path}"));
        // A trailing capture-all matches exactly what ** matches.
        assertThat(RouteService.normalizePathPattern("/o/catalog/{*rest}"))
                .isEqualTo(RouteService.normalizePathPattern("/o/catalog/**"));
        assertThat(RouteService.normalizePathPattern("/o/{id:\\d+}"))
                .isEqualTo(RouteService.normalizePathPattern("/o/{n:\\d+}"));
    }

    @Test
    void differentShapesStayDifferent() {
        assertThat(RouteService.normalizePathPattern("/o/items/{id}"))
                .isNotEqualTo(RouteService.normalizePathPattern("/o/items/{id}/details"));
        assertThat(RouteService.normalizePathPattern("/o/{id:\\d+}"))
                .isNotEqualTo(RouteService.normalizePathPattern("/o/{id}"));
        assertThat(RouteService.normalizePathPattern("/o/items/*"))
                .isNotEqualTo(RouteService.normalizePathPattern("/o/items/**"));
    }
}
