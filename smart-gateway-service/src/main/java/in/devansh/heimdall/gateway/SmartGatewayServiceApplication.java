package in.devansh.heimdall.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

import in.devansh.heimdall.gateway.idempotency.IdempotencyProperties;
import in.devansh.heimdall.gateway.proxy.ProxyProperties;

// The gateway has no user accounts, so skip the generated in-memory user and its password log line.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties({ProxyProperties.class, IdempotencyProperties.class})
@EnableScheduling
public class SmartGatewayServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(SmartGatewayServiceApplication.class, args);
	}

}
