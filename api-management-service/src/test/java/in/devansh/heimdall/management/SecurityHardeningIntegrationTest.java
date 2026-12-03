package in.devansh.heimdall.management;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import in.devansh.heimdall.management.config.JwtKeys;
import in.devansh.heimdall.management.repository.ManagementUserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Regression tests for the Phase 0 security fixes. */
class SecurityHardeningIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private JwtKeys jwtKeys;

    @Autowired
    private ManagementUserRepository managementUserRepository;

    // --- Seeded credentials (#2) ---

    @Test
    void platformAdminUsesConfiguredPasswordNotTheSeededOne() throws Exception {
        assertThat(platformToken()).isNotBlank();

        mockMvc.perform(withIp(post("/api/auth/login"), "10.0.0.1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(PLATFORM_ADMIN, "platform123")))
                .andExpect(status().isUnauthorized());
    }

    // --- Login brute force (#11) ---

    @Test
    void repeatedFailedLoginsAreThrottled() throws Exception {
        for(int attempt = 0; attempt < 5; attempt++) {
            mockMvc.perform(withIp(post("/api/auth/login"), "10.0.0.2")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(loginJson("throttle-probe", "wrong-password")))
                    .andExpect(status().isUnauthorized());
        }

        mockMvc.perform(withIp(post("/api/auth/login"), "10.0.0.2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("throttle-probe", "wrong-password")))
                .andExpect(status().isTooManyRequests());
    }

    // --- Token revocation and validation (#4, #1) ---

    @Test
    void updatingTenantAdminRevokesTheirExistingTokens() throws Exception {
        String platform = platformToken();
        long organizationId = createActiveOrganization(platform, "Revocation Org", "revocation-org");
        createTenantAdmin(platform, organizationId, "revocation-admin", "first-password-1");

        String oldToken = login("revocation-admin", "first-password-1");

        mockMvc.perform(get("/api/tenant/organization").header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/platform/organizations/" + organizationId + "/tenant-admin")
                        .header("Authorization", "Bearer " + platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tenantAdminJson("revocation-admin", "second-password-2")))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/tenant/organization").header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isUnauthorized());

        String newToken = login("revocation-admin", "second-password-2");
        mockMvc.perform(get("/api/tenant/organization").header("Authorization", "Bearer " + newToken))
                .andExpect(status().isOk());
    }

    @Test
    void onlyCurrentCorrectlySignedTokensForThisAudienceAreAccepted() throws Exception {
        long tokenVersion = managementUserRepository.findByUsername(PLATFORM_ADMIN).get().getTokenVersion();

        // Positive control: a fully valid token works, so the rejections below are for the stated reason.
        assertPlatformAccess(jwtEncoder, claims(tokenVersion, "heimdall-management"), 200);

        // Signed by some other RSA key.
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair other = generator.generateKeyPair();
        JwtEncoder otherKey = NimbusJwtEncoder.withKeyPair((RSAPublicKey) other.getPublic(),
                (RSAPrivateKey) other.getPrivate()).build();
        assertPlatformAccess(otherKey, claims(tokenVersion, "heimdall-management"), 401);

        // Algorithm confusion: HS256 keyed with the (public) RSA key must not pass as RS256.
        byte[] publicKey = jwtKeys.getSigningKey().toRSAPublicKey().getEncoded();
        JwtEncoder confused = NimbusJwtEncoder.withSecretKey(new SecretKeySpec(publicKey, "HmacSHA256"))
                .algorithm(MacAlgorithm.HS256).build();
        String forged = confused.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims(tokenVersion, "heimdall-management"))).getTokenValue();
        mockMvc.perform(get("/api/platform/organizations").header("Authorization", "Bearer " + forged))
                .andExpect(status().isUnauthorized());
        assertPlatformAccess(jwtEncoder, claims(tokenVersion, "some-other-service"), 401);
        assertPlatformAccess(jwtEncoder, claims(tokenVersion + 1, "heimdall-management"), 401);
    }

    // --- Slug immutability (#5) ---

    @Test
    void organizationSlugCannotBeChanged() throws Exception {
        String platform = platformToken();
        long organizationId = createActiveOrganization(platform, "Slug Org", "slug-org");

        mockMvc.perform(put("/api/platform/organizations/" + organizationId)
                        .header("Authorization", "Bearer " + platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Slug Org\",\"slug\":\"stolen-slug\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/platform/organizations/" + organizationId)
                        .header("Authorization", "Bearer " + platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Slug Org Renamed\",\"slug\":\"slug-org\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void slugsTheGatewayServesItselfAreReserved() throws Exception {
        mockMvc.perform(post("/api/platform/organizations")
                        .header("Authorization", "Bearer " + platformToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Health Org\",\"slug\":\"health\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminTokensCarryTheAnalyticsAudience() throws Exception {
        assertThat(audience(platformToken())).containsExactly("heimdall-management", "heimdall-analytics");
        assertThat(audience(login("gateway-service", "test-gateway-service-password")))
                .containsExactly("heimdall-management");
    }

    @SuppressWarnings("unchecked")
    private static List<String> audience(String token) {
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                StandardCharsets.UTF_8);
        // A single audience may be encoded as a plain string.
        Object audience = JsonPath.read(payload, "$.aud");
        return audience instanceof String ? Collections.singletonList((String) audience) : (List<String>) audience;
    }

    // --- Correlation IDs (#6) ---

    @Test
    void oversizedCorrelationIdIsReplacedAndDoesNotBreakAuditedWrites() throws Exception {
        String longId = "x".repeat(200);

        MvcResult result = mockMvc.perform(post("/api/platform/organizations")
                        .header("Authorization", "Bearer " + platformToken())
                        .header("X-Correlation-ID", longId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Correlation Org\",\"slug\":\"correlation-org\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        assertThat(result.getResponse().getHeader("X-Correlation-ID")).isNotEqualTo(longId).hasSize(36);
    }

    // --- Route validation: SSRF, header rules, path patterns (#3, #7) ---

    @Test
    void unsafeRoutesAreRejectedAndSafeOnesAccepted() throws Exception {
        String platform = platformToken();
        long organizationId = createActiveOrganization(platform, "Route Org", "route-org");
        createTenantAdmin(platform, organizationId, "route-admin", "route-password-1");
        String tenant = login("route-admin", "route-password-1");

        String noRules = "[]";

        createRoute(tenant, "r1", "/route-org/a/**", "http://127.0.0.1:8081", noRules, 400);
        createRoute(tenant, "r2", "/route-org/a/**", "http://169.254.169.254", noRules, 400);
        createRoute(tenant, "r3", "/route-org/a/**", "http://93.184.215.14",
                "[{\"direction\":\"REQUEST\",\"action\":\"ADD\",\"headerName\":\"Host\",\"headerValue\":\"x\"}]", 400);
        createRoute(tenant, "r4", "/route-org/{", "http://93.184.215.14", noRules, 400);
        createRoute(tenant, "r5", "/route-org/../other-org/**", "http://93.184.215.14", noRules, 400);

        createRoute(tenant, "r6", "/route-org/a/**", "http://93.184.215.14", noRules, 400, 60_001);

        createRoute(tenant, "orders", "/route-org/orders/**", "http://93.184.215.14",
                "[{\"direction\":\"REQUEST\",\"action\":\"ADD\",\"headerName\":\"Authorization\",\"headerValue\":\"Bearer upstream\"}]",
                201);
    }

    // --- Error handling (#15) ---

    @Test
    void frameworkErrorsKeepTheirStatusInsteadOfBecoming500() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/platform/does-not-exist")
                        .header("Authorization", "Bearer " + platformToken()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/platform/organizations/not-a-number")
                        .header("Authorization", "Bearer " + platformToken()))
                .andExpect(status().isBadRequest());
    }

    private void createRoute(String tenantToken, String routeId, String pathPattern, String target,
                             String headerRules, int expectedStatus) throws Exception {
        createRoute(tenantToken, routeId, pathPattern, target, headerRules, expectedStatus, 2000);
    }

    private void createRoute(String tenantToken, String routeId, String pathPattern, String target,
                             String headerRules, int expectedStatus, int timeoutMs) throws Exception {
        String body = "{\"routeId\":\"" + routeId + "\",\"name\":\"Route " + routeId + "\"," +
                "\"pathPattern\":\"" + pathPattern + "\",\"targetBaseUrl\":\"" + target + "\"," +
                "\"targetPathPrefix\":\"/\",\"requestsPerMinute\":60,\"responseTimeoutMs\":" + timeoutMs + "," +
                "\"idempotencyEnabled\":false,\"active\":true,\"allowedMethods\":[\"GET\"]," +
                "\"headerRules\":" + headerRules + "}";

        mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void tokensAreRs256WithAKeyIdThatThePublicKeySetPublishes() throws Exception {
        String token = login(PLATFORM_ADMIN, PLATFORM_ADMIN_PASSWORD);
        String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);
        assertThat(header).contains("\"alg\":\"RS256\"").contains("\"kid\":\"" + jwtKeys.getKeyId() + "\"");

        String jwks = mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", org.hamcrest.Matchers.containsString("max-age=300")))
                .andReturn().getResponse().getContentAsString();
        List<String> kids = JsonPath.read(jwks, "$.keys[*].kid");
        assertThat(kids).containsExactly(jwtKeys.getKeyId());
        // Only public parameters: no private exponent or CRT values.
        List<Object> privateParts = JsonPath.read(jwks, "$.keys[*].d");
        assertThat(privateParts).isEmpty();
    }

    private JwtClaimsSet claims(long tokenVersion, String audience) {
        Instant now = Instant.now();
        return JwtClaimsSet.builder()
                .issuer("heimdall-api-management")
                .audience(Collections.singletonList(audience))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .subject(PLATFORM_ADMIN)
                .claim("role", "PLATFORM_ADMIN")
                .claim("tv", tokenVersion)
                .build();
    }

    private void assertPlatformAccess(JwtEncoder encoder, JwtClaimsSet claims, int expectedStatus) throws Exception {
        String token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();

        mockMvc.perform(get("/api/platform/organizations").header("Authorization", "Bearer " + token))
                .andExpect(status().is(expectedStatus));
    }

    private static MockHttpServletRequestBuilder withIp(MockHttpServletRequestBuilder builder, String ip) {
        return builder.with(request -> {
            request.setRemoteAddr(ip);
            return request;
        });
    }
}
