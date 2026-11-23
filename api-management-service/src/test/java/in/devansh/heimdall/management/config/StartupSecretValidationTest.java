package in.devansh.heimdall.management.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StartupSecretValidationTest {

    private static final String GOOD_SECRET = "Q2hhbmdlZCBzZWNyZXQgZm9yIHRlc3RzIG9ubHkgLSA0OCBieXRlcyBsb25n";

    @Test
    void jwtPropertiesAcceptStrongSecret() {
        assertThatCode(() -> new JwtProperties(GOOD_SECRET, "issuer", "audience", "analytics", 900))
                .doesNotThrowAnyException();
    }

    @Test
    void jwtPropertiesRejectMissingShortOrPlaceholderSecrets() {
        assertThatThrownBy(() -> new JwtProperties(null, "issuer", "audience", "analytics", 900))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("too-short", "issuer", "audience", "analytics", 900))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("change-me-generate-with-openssl-rand-base64-48",
                "issuer", "audience", "analytics", 900)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties(GOOD_SECRET, "issuer", "audience", "analytics", 0))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void systemAccountPasswordsMustBeStrongAndNotPlaceholders() {
        assertThatCode(() -> SystemAccountInitializer.requireStrong("VAR", "a-long-enough-password"))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> SystemAccountInitializer.requireStrong("VAR", ""))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SystemAccountInitializer.requireStrong("VAR", "platform123"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SystemAccountInitializer.requireStrong("VAR", "change-me-platform-admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SystemAccountInitializer.requireStrong("VAR", "x".repeat(73)))
                .isInstanceOf(IllegalStateException.class);
    }
}
