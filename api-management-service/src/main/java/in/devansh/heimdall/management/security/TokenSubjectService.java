package in.devansh.heimdall.management.security;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;

import in.devansh.heimdall.management.entity.ManagementUser;
import in.devansh.heimdall.management.repository.ManagementUserRepository;

/**
 * Checks that the user a token was issued to still matches the database, so that
 * disabling, deleting, re-crediting or re-assigning a user revokes their tokens immediately.
 */
@Service
public class TokenSubjectService {

    private final ManagementUserRepository managementUserRepository;

    public TokenSubjectService(ManagementUserRepository managementUserRepository) {
        this.managementUserRepository = managementUserRepository;
    }

    @Transactional(readOnly = true)
    public boolean isCurrent(String username, String role, Long organizationId, Long tokenVersion) {
        if(username == null || role == null || tokenVersion == null) {
            return false;
        }

        Optional<ManagementUser> found = managementUserRepository.findByUsername(username);

        if(!found.isPresent()) {
            return false;
        }

        ManagementUser user = found.get();

        if(!user.isEnabled() || user.getTokenVersion() != tokenVersion) {
            return false;
        }

        if(!role.equals(user.getRole().getName())) {
            return false;
        }

        Long userOrganizationId = user.getOrganization() == null ? null : user.getOrganization().getId();

        return Objects.equals(userOrganizationId, organizationId);
    }
}
