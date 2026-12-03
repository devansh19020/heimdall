package in.devansh.heimdall.management.config;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StartupSecretValidationTest {

    @Test
    void jwtPropertiesRequireAKeyAndRejectThePlaceholder() {
        assertThatCode(() -> new JwtProperties("a-key", null, "issuer", "audience", "analytics", 900))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> new JwtProperties(" ", null, "issuer", "audience", "analytics", 900))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("change-me-run-scripts-generate-jwt-key", null, "issuer", "audience",
                "analytics", 900)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtProperties("a-key", null, "issuer", "audience", "analytics", 0))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void jwtKeysLoadBase64OrPemAndPublishOnlyPublicKeys() throws Exception {
        KeyPair current = rsa(2048);
        KeyPair previous = rsa(2048);
        String base64 = Base64.getEncoder().encodeToString(current.getPrivate().getEncoded());
        String pem = "-----BEGIN PRIVATE KEY-----\\n" + base64 + "\\n-----END PRIVATE KEY-----";
        String previousPublic = Base64.getEncoder().encodeToString(previous.getPublic().getEncoded());

        JwtKeys keys = JwtKeys.load(base64, previousPublic);
        assertThat(JwtKeys.load(pem, null).getKeyId()).isEqualTo(keys.getKeyId());
        assertThat(keys.getPublicKeys().getKeys()).hasSize(2);
        assertThat(keys.getPublicKeys().getKeys().get(0).getKeyID()).isEqualTo(keys.getKeyId());
        assertThat(keys.getPublicKeys().getKeys()).noneMatch(key -> key.isPrivate());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> published = (List<Map<String, Object>>) keys.toPublicJson().get("keys");
        assertThat(published).hasSize(2).allSatisfy(key ->
                assertThat(key).containsKeys("kty", "n", "e", "kid").doesNotContainKeys("d", "p", "q", "dp", "dq", "qi"));
    }

    @Test
    void jwtKeysRejectSmallOrMalformedKeys() throws Exception {
        String small = Base64.getEncoder().encodeToString(rsa(1024).getPrivate().getEncoded());
        assertThatThrownBy(() -> JwtKeys.load(small, null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("1024 bits");
        assertThatThrownBy(() -> JwtKeys.load("not a key", null)).isInstanceOf(IllegalStateException.class);
        String good = Base64.getEncoder().encodeToString(rsa(2048).getPrivate().getEncoded());
        assertThatThrownBy(() -> JwtKeys.load(good, "bm90LWEta2V5")).isInstanceOf(IllegalStateException.class);
    }

    private static KeyPair rsa(int bits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        return generator.generateKeyPair();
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
