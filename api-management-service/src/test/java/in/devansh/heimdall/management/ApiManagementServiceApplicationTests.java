package in.devansh.heimdall.management;

import org.junit.jupiter.api.Test;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Boots the service against real infrastructure: Flyway migrations, JPA validation, Kafka and Redis. */
class ApiManagementServiceApplicationTests extends AbstractIntegrationTest {

	@Test
	void startsAndServesHealth() throws Exception {
		mockMvc.perform(get("/health")).andExpect(status().isOk());
	}

}
