package in.devansh.heimdall.management;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApiKeyIntegrationTest extends AbstractIntegrationTest {

    private static final String GATEWAY_PASSWORD = "test-gateway-service-password";

    @Test
    void keyIsShownOnceStoredAsHashPublishedToTheGatewayAndRevocable() throws Exception {
        String tenant = tenant("Keys Org", "keys-org", "keys-admin");

        MvcResult created = mockMvc.perform(post("/api/tenant/api-keys")
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"mobile app\",\"scopes\":[\"orders:read\"],\"expiresInDays\":30}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.apiKey.status").value("ACTIVE"))
                .andExpect(jsonPath("$.apiKey.keyHash").doesNotExist())
                .andReturn();

        String body = created.getResponse().getContentAsString();
        String key = JsonPath.read(body, "$.key");
        String prefix = JsonPath.read(body, "$.apiKey.keyPrefix");
        int id = JsonPath.read(body, "$.apiKey.id");

        assertThat(key).matches("^hk_[A-Za-z0-9]{12}_[A-Za-z0-9]{40}$").startsWith("hk_" + prefix + "_");

        // Listing never returns the key or its hash.
        String listed = mockMvc.perform(get("/api/tenant/api-keys").header("Authorization", "Bearer " + tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].keyPrefix").value(prefix))
                .andReturn().getResponse().getContentAsString();
        assertThat(listed).doesNotContain(key.substring(16)).doesNotContain("keyHash");

        // The gateway gets the SHA-256 of the key, the organization and the scopes.
        String gateway = login("gateway-service", GATEWAY_PASSWORD);
        String published = gatewayKeys(gateway);
        List<String> hashes = JsonPath.read(published, "$[?(@.keyPrefix == '" + prefix + "')].keyHash");
        List<List<String>> scopes = JsonPath.read(published, "$[?(@.keyPrefix == '" + prefix + "')].scopes");
        assertThat(hashes).containsExactly(sha256Hex(key));
        assertThat(scopes.get(0)).containsExactly("orders:read");

        mockMvc.perform(delete("/api/tenant/api-keys/" + id).header("Authorization", "Bearer " + tenant))
                .andExpect(status().isNoContent());
        // Revoking twice is harmless.
        mockMvc.perform(delete("/api/tenant/api-keys/" + id).header("Authorization", "Bearer " + tenant))
                .andExpect(status().isNoContent());

        assertThat(gatewayKeys(gateway)).doesNotContain(prefix);
        mockMvc.perform(get("/api/tenant/api-keys").header("Authorization", "Bearer " + tenant))
                .andExpect(jsonPath("$[0].status").value("REVOKED"));

        mockMvc.perform(get("/api/tenant/audit-records").header("Authorization", "Bearer " + tenant))
                .andExpect(jsonPath("$[*].action", hasItems("CREATE_API_KEY", "REVOKE_API_KEY")));
    }

    @Test
    void tenantsCannotSeeOrRevokeEachOthersKeys() throws Exception {
        String owner = tenant("Key Owner", "key-owner", "key-owner-admin");
        String other = tenant("Key Other", "key-other", "key-other-admin");

        String body = mockMvc.perform(post("/api/tenant/api-keys")
                        .header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"backend\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(body, "$.apiKey.id");
        String prefix = JsonPath.read(body, "$.apiKey.keyPrefix");

        mockMvc.perform(delete("/api/tenant/api-keys/" + id).header("Authorization", "Bearer " + other))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/tenant/api-keys").header("Authorization", "Bearer " + other))
                .andExpect(jsonPath("$[*].keyPrefix", not(hasItem(prefix))));

        // Only the gateway service account may read the published keys.
        mockMvc.perform(get("/api/gateway/api-keys").header("Authorization", "Bearer " + owner))
                .andExpect(status().isForbidden());
    }

    @Test
    void keyAndRouteAuthInputIsValidated() throws Exception {
        String tenant = tenant("Key Validation", "key-validation", "key-validation-admin");

        createKey(tenant, "{\"name\":\"x\",\"scopes\":[\"Not A Scope\"]}", 400);
        createKey(tenant, "{\"name\":\"x\",\"expiresInDays\":0}", 400);
        createKey(tenant, "{\"name\":\"\"}", 400);

        createRoute(tenant, "open-with-scopes", "NONE", "[\"orders:read\"]", 400);
        createRoute(tenant, "bad-mode", "PASSWORD", "[]", 400);

        mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("secured", "API_KEY", "[\"orders:read\"]")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.authMode").value("API_KEY"))
                .andExpect(jsonPath("$.requiredScopes[0]").value("orders:read"));

        String routes = mockMvc.perform(get("/api/gateway/routes")
                        .header("Authorization", "Bearer " + login("gateway-service", GATEWAY_PASSWORD)))
                .andReturn().getResponse().getContentAsString();
        List<String> modes = JsonPath.read(routes, "$[?(@.routeId == 'secured')].authMode");
        assertThat(modes).containsExactly("API_KEY");
    }

    private String tenant(String name, String slug, String username) throws Exception {
        String platform = platformToken();
        long organizationId = createActiveOrganization(platform, name, slug);
        createTenantAdmin(platform, organizationId, username, "tenant-password-1");
        return login(username, "tenant-password-1");
    }

    private String gatewayKeys(String gatewayToken) throws Exception {
        return mockMvc.perform(get("/api/gateway/api-keys").header("Authorization", "Bearer " + gatewayToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private void createKey(String tenantToken, String body, int expectedStatus) throws Exception {
        mockMvc.perform(post("/api/tenant/api-keys")
                        .header("Authorization", "Bearer " + tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is(expectedStatus));
    }

    private void createRoute(String tenantToken, String routeId, String authMode, String scopes,
                             int expectedStatus) throws Exception {
        mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson(routeId, authMode, scopes)))
                .andExpect(status().is(expectedStatus));
    }

    private static String routeJson(String routeId, String authMode, String scopes) {
        return "{\"routeId\":\"" + routeId + "\",\"name\":\"Route " + routeId + "\"," +
                "\"pathPattern\":\"/key-validation/" + routeId + "/**\",\"targetBaseUrl\":\"http://93.184.215.14\"," +
                "\"targetPathPrefix\":\"/\",\"responseTimeoutMs\":2000,\"active\":true," +
                "\"allowedMethods\":[\"GET\"],\"headerRules\":[]," +
                "\"authMode\":\"" + authMode + "\",\"requiredScopes\":" + scopes + "}";
    }

    private static String sha256Hex(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
