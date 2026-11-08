package ar.edu.utn.frc.tup.p4.usersservice.privacy.security;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Component;

/**
 * Platform support sees no identity and no export. A support session is a
 * platform account that carries an organization in the gateway context; any
 * privacy admin endpoint refuses it.
 */
@Component
public class PrivacySupportDenial {

    /** Accounts. */
    private final UserRepository users;

    /** @param userRepository accounts */
    public PrivacySupportDenial(UserRepository userRepository) {
        this.users = userRepository;
    }

    /**
     * @param principal the authenticated caller
     */
    public void requireNoSupportSession(GatewayPrincipal principal) {
        boolean platformAccount = users.findById(principal.id())
                .map(user -> user.getOrganizationId() == null).orElse(false);
        if (platformAccount && principal.organizationId() != null) {
            throw ApiException.accessDenied();
        }
    }
}
