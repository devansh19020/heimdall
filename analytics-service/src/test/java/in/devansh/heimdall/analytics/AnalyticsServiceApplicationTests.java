package in.devansh.heimdall.analytics;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Context-load test for the service as configured today.
 *
 * AnalyticsServiceApplication excludes MongoAutoConfiguration until access-event storage is
 * built (Phase 4). That phase removes the exclusion and replaces this with a Testcontainers
 * test against the compose image (mongo:7; see compose.yaml for why not mongo:8).
 */
@SpringBootTest
class AnalyticsServiceApplicationTests {

	@Test
	void contextLoads() {
	}

}
