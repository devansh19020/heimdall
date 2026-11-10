package in.devansh.heimdall.management;

import com.jayway.jsonpath.JsonPath;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base for tests that run the whole service against real MySQL, Redis and Kafka containers.
 * Skipped, not failed, when Docker is not available.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestPropertySource(locations = "classpath:integration-test.properties")
@Testcontainers(disabledWithoutDocker = true)
public abstract class AbstractIntegrationTest {

    protected static final String PLATFORM_ADMIN = "platform-admin";
    protected static final String PLATFORM_ADMIN_PASSWORD = "test-platform-admin-password";

    @Autowired
    protected MockMvc mockMvc;

    protected String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(username, password)))
                .andExpect(status().isOk())
                .andReturn();

        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }

    protected String platformToken() throws Exception {
        return login(PLATFORM_ADMIN, PLATFORM_ADMIN_PASSWORD);
    }

    /** Creates an organization and moves it to ACTIVE. Returns its id. */
    protected long createActiveOrganization(String platformToken, String name, String slug) throws Exception {
        MvcResult created = mockMvc.perform(post("/api/platform/organizations")
                        .header("Authorization", "Bearer " + platformToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"slug\":\"" + slug + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        long id = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();

        mockMvc.perform(patch("/api/platform/organizations/" + id + "/status")
                        .header("Authorization", "Bearer " + platformToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        return id;
    }

    protected void createTenantAdmin(String platformToken, long organizationId,
                                     String username, String password) throws Exception {
        mockMvc.perform(post("/api/platform/organizations/" + organizationId + "/tenant-admin")
                        .header("Authorization", "Bearer " + platformToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tenantAdminJson(username, password)))
                .andExpect(status().isCreated());
    }

    protected static String loginJson(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
    }

    protected static String tenantAdminJson(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\",\"enabled\":true}";
    }
}
