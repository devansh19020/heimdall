package in.devansh.heimdall.management;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.util.List;

import in.devansh.heimdall.management.entity.ControlPlaneAuditRecord;
import in.devansh.heimdall.management.repository.ControlPlaneAuditRecordRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuditAndMaskingIntegrationTest extends AbstractIntegrationTest {

    private static final String GATEWAY_PASSWORD = "test-gateway-service-password";
    private static final String SECRET = "upstream-secret-7f3a9c";

    @Autowired
    private ControlPlaneAuditRecordRepository auditRecords;

    @Test
    void successesAndFailuresAreAuditedWithTheCallerAndCorrelationId() throws Exception {
        String tenant = tenant("Audit Org", "audit-org", "audit-admin");

        mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenant)
                        .header("X-Correlation-ID", "audit-success-0001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("orders", "/audit-org/orders/**", "[]")))
                .andExpect(status().isCreated());

        // Same routeId again: refused, and the refusal is audited even though its transaction rolled back.
        mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenant)
                        .header("X-Correlation-ID", "audit-failure-0001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("orders", "/audit-org/other/**", "[]")))
                .andExpect(status().isConflict());

        ControlPlaneAuditRecord success = only("CREATE_ROUTE", "audit-success-0001");
        assertThat(success.getResult()).isEqualTo("SUCCESS");
        assertThat(success.getActor()).isEqualTo("audit-admin");
        assertThat(success.getResourceId()).isEqualTo("orders");
        assertThat(success.getOrganization()).isNotNull();

        ControlPlaneAuditRecord failure = only("CREATE_ROUTE", "audit-failure-0001");
        assertThat(failure.getResult()).isEqualTo("FAILURE");
        assertThat(failure.getActor()).isEqualTo("audit-admin");
        assertThat(failure.getResourceId()).isEqualTo("orders");
        assertThat(failure.getDetails()).startsWith("409 ");
        assertThat(failure.getOrganization().getId()).isEqualTo(success.getOrganization().getId());

        // The tenant sees both in its own audit log.
        mockMvc.perform(get("/api/tenant/audit-records").header("Authorization", "Bearer " + tenant))
                .andExpect(jsonPath("$[?(@.action == 'CREATE_ROUTE' && @.result == 'FAILURE')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.action == 'CREATE_ROUTE' && @.result == 'SUCCESS')]").isNotEmpty());
    }

    @Test
    void loginsAreAudited() throws Exception {
        tenant("Login Audit", "login-audit", "login-audit-admin");

        mockMvc.perform(post("/api/auth/login")
                        .header("X-Correlation-ID", "login-failure-0001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("login-audit-admin", "wrong-password")))
                .andExpect(status().isUnauthorized());

        ControlPlaneAuditRecord failure = only("LOGIN", "login-failure-0001");
        assertThat(failure.getResult()).isEqualTo("FAILURE");
        assertThat(failure.getActor()).isEqualTo("login-audit-admin");
        assertThat(failure.getDetails()).startsWith("401 ").doesNotContain("wrong-password");

        mockMvc.perform(post("/api/auth/login")
                        .header("X-Correlation-ID", "login-success-0001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("login-audit-admin", "tenant-password-1")))
                .andExpect(status().isOk());

        ControlPlaneAuditRecord success = only("LOGIN", "login-success-0001");
        assertThat(success.getResult()).isEqualTo("SUCCESS");
        assertThat(success.getActor()).isEqualTo("login-audit-admin");
        assertThat(success.getDetails()).isEqualTo("Signed in as TENANT_ADMIN");
        assertThat(success.getOrganization()).isNotNull();
    }

    @Test
    void requestHeaderValuesAreHiddenFromTenantsButReachTheGateway() throws Exception {
        String tenant = tenant("Mask Org", "mask-org", "mask-admin");
        String rules = "[{\"direction\":\"REQUEST\",\"action\":\"ADD\",\"headerName\":\"X-Upstream-Key\"," +
                "\"headerValue\":\"" + SECRET + "\"}," +
                "{\"direction\":\"RESPONSE\",\"action\":\"ADD\",\"headerName\":\"X-Served-By\",\"headerValue\":\"heimdall\"}]";

        String created = mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("masked", "/mask-org/masked/**", rules)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.headerRules[?(@.headerName == 'X-Upstream-Key')].valueMasked").value(true))
                .andExpect(jsonPath("$.headerRules[?(@.headerName == 'X-Served-By')].headerValue").value("heimdall"))
                .andReturn().getResponse().getContentAsString();
        assertThat(created).doesNotContain(SECRET);
        int id = JsonPath.read(created, "$.id");

        assertThat(tenantGet(tenant, "/api/tenant/routes/" + id)).doesNotContain(SECRET);
        assertThat(tenantGet(tenant, "/api/tenant/route-versions/masked")).doesNotContain(SECRET);
        assertThat(gatewayRoutes()).contains(SECRET);

        // An edit sends the hidden rule back without a value: the stored value is kept.
        String unchanged = "[{\"direction\":\"REQUEST\",\"action\":\"ADD\",\"headerName\":\"X-Upstream-Key\"}]";
        mockMvc.perform(put("/api/tenant/routes/" + id)
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("masked", "/mask-org/masked/**", unchanged)))
                .andExpect(status().isOk());
        assertThat(gatewayRoutes()).contains(SECRET);

        // A new value replaces it.
        String rotated = "[{\"direction\":\"REQUEST\",\"action\":\"ADD\",\"headerName\":\"X-Upstream-Key\"," +
                "\"headerValue\":\"rotated-value\"}]";
        mockMvc.perform(put("/api/tenant/routes/" + id)
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("masked", "/mask-org/masked/**", rotated)))
                .andExpect(status().isOk());
        assertThat(gatewayRoutes()).contains("rotated-value").doesNotContain(SECRET);
        assertThat(tenantGet(tenant, "/api/tenant/route-versions/masked")).doesNotContain("rotated-value");
    }

    @Test
    void equivalentPathPatternsAreRefusedWithinAnOrganization() throws Exception {
        String tenant = tenant("Path Org", "path-org", "path-admin");

        String created = mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("item", "/path-org/items/{id}", "[]")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(created, "$.id");

        // Only the variable name differs: the same paths would match.
        mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("item-by-key", "/path-org/items/{key}", "[]")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Route 'item' already uses an equivalent pathPattern"));

        mockMvc.perform(post("/api/tenant/routes")
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("item-details", "/path-org/items/{id}/details", "[]")))
                .andExpect(status().isCreated());

        // A route doesn't conflict with itself on update.
        mockMvc.perform(put("/api/tenant/routes/" + id)
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routeJson("item", "/path-org/items/{itemId}", "[]")))
                .andExpect(status().isOk());
    }

    private ControlPlaneAuditRecord only(String action, String correlationId) {
        List<ControlPlaneAuditRecord> matches = new ArrayList<ControlPlaneAuditRecord>();
        for(ControlPlaneAuditRecord record : auditRecords.findAll()) {
            if(action.equals(record.getAction()) && correlationId.equals(record.getCorrelationId())) {
                matches.add(record);
            }
        }
        assertThat(matches).hasSize(1);
        return matches.get(0);
    }

    private String tenant(String name, String slug, String username) throws Exception {
        String platform = platformToken();
        long organizationId = createActiveOrganization(platform, name, slug);
        createTenantAdmin(platform, organizationId, username, "tenant-password-1");
        return login(username, "tenant-password-1");
    }

    private String tenantGet(String tenant, String path) throws Exception {
        return mockMvc.perform(get(path).header("Authorization", "Bearer " + tenant))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String gatewayRoutes() throws Exception {
        return mockMvc.perform(get("/api/gateway/routes")
                        .header("Authorization", "Bearer " + login("gateway-service", GATEWAY_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static String routeJson(String routeId, String pathPattern, String headerRules) {
        return "{\"routeId\":\"" + routeId + "\",\"name\":\"Route " + routeId + "\"," +
                "\"pathPattern\":\"" + pathPattern + "\",\"targetBaseUrl\":\"http://93.184.215.14\"," +
                "\"targetPathPrefix\":\"/\",\"responseTimeoutMs\":2000,\"active\":true," +
                "\"allowedMethods\":[\"GET\"],\"headerRules\":" + headerRules + "," +
                "\"authMode\":\"NONE\",\"requiredScopes\":[]}";
    }
}
