package in.devansh.heimdall.management;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UiAccessIntegrationTest extends AbstractIntegrationTest {

    @Test
    void theAdminUiOriginMayCallTheApiOthersMayNot() throws Exception {
        mockMvc.perform(options("/api/auth/login")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,x-correlation-id"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));

        mockMvc.perform(options("/api/tenant/routes")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden());

        // The real response carries the CORS header and exposes the correlation ID to the UI.
        mockMvc.perform(post("/api/auth/login")
                        .header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(PLATFORM_ADMIN, PLATFORM_ADMIN_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Expose-Headers", "X-Correlation-ID"));
    }

    @Test
    void responsesForbidRenderingAndTheOldStaticUiIsGone() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"));

        mockMvc.perform(get("/index.html")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/app.js")).andExpect(status().isUnauthorized());
    }

    @Test
    void thePlatformAdminSeesFailedSignInsWhichBelongToNoOrganization() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .header("X-Correlation-ID", "ui-audit-failed-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("nobody-here", "wrong-password")))
                .andExpect(status().isUnauthorized());

        String platform = platformToken();
        mockMvc.perform(get("/api/platform/audit-records").param("scope", "platform")
                        .header("Authorization", "Bearer " + platform))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.correlationId == 'ui-audit-failed-login')].result").value("FAILURE"))
                .andExpect(jsonPath("$[?(@.correlationId == 'ui-audit-failed-login')].actor").value("nobody-here"));

        long organizationId = createActiveOrganization(platform, "Audit View Org", "audit-view-org");
        mockMvc.perform(get("/api/platform/audit-records").param("organizationId", String.valueOf(organizationId))
                        .header("Authorization", "Bearer " + platform))
                .andExpect(jsonPath("$[*].organizationId").isNotEmpty())
                .andExpect(jsonPath("$[?(@.organizationId != " + organizationId + ")]").isEmpty());

        createTenantAdmin(platform, organizationId, "audit-view-admin", "tenant-password-1");
        String tenant = login("audit-view-admin", "tenant-password-1");
        mockMvc.perform(get("/api/platform/audit-records").header("Authorization", "Bearer " + tenant))
                .andExpect(status().isForbidden());
    }
}
