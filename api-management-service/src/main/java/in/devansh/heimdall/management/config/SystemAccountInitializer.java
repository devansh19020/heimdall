package in.devansh.heimdall.management.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

import in.devansh.heimdall.management.entity.ManagementUser;
import in.devansh.heimdall.management.repository.ManagementUserRepository;

/**
 * Makes the environment the source of truth for the passwords of the two system accounts
 * seeded by Flyway (V3). The seeded bcrypt hashes are committed to git, so they are
 * replaced at startup and never stay usable.
 */
@Component
public class SystemAccountInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SystemAccountInitializer.class);

    static final String PLATFORM_ADMIN_USERNAME = "platform-admin";
    static final String GATEWAY_SERVICE_USERNAME = "gateway-service";
    static final int MIN_PASSWORD_LENGTH = 12;
    static final int MAX_PASSWORD_BYTES = 72;

    private final ManagementUserRepository managementUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final String platformAdminPassword;
    private final String gatewayServicePassword;

    public SystemAccountInitializer(ManagementUserRepository managementUserRepository,
                                    PasswordEncoder passwordEncoder,
                                    @Value("${bootstrap.platform-admin-password}") String platformAdminPassword,
                                    @Value("${bootstrap.gateway-service-password}") String gatewayServicePassword) {
        this.managementUserRepository = managementUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.platformAdminPassword = requireStrong("GATEKEEPER_PLATFORM_ADMIN_PASSWORD", platformAdminPassword);
        this.gatewayServicePassword = requireStrong("GATEKEEPER_GATEWAY_PASSWORD", gatewayServicePassword);
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        sync(PLATFORM_ADMIN_USERNAME, platformAdminPassword);
        sync(GATEWAY_SERVICE_USERNAME, gatewayServicePassword);
    }

    private void sync(String username, String password) {
        Optional<ManagementUser> found = managementUserRepository.findByUsername(username);

        if(!found.isPresent()) {
            log.warn("System account '{}' does not exist; skipping password sync", username);
            return;
        }

        ManagementUser user = found.get();

        if(passwordEncoder.matches(password, user.getPasswordHash())) {
            return;
        }

        user.setPasswordHash(passwordEncoder.encode(password));
        user.setTokenVersion(user.getTokenVersion() + 1);
        user.setUpdatedAt(LocalDateTime.now());
        log.info("Password for system account '{}' updated from configuration", username);
    }

    static String requireStrong(String variable, String password) {
        if(password == null || password.trim().isEmpty()) {
            throw new IllegalStateException(variable + " is not set (see .env.example)");
        }
        if(password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException(variable + " must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }
        if(password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new IllegalStateException(variable + " must be at most " + MAX_PASSWORD_BYTES + " bytes (bcrypt limit)");
        }
        if(password.toLowerCase(Locale.ENGLISH).contains("change-me")) {
            throw new IllegalStateException(variable + " still holds the placeholder from .env.example");
        }
        return password;
    }
}
