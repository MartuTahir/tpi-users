package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * DEC-56: the maximum of trusted devices that applies to a user: their
 * organization's own value, or else the platform's. A platform account has
 * no organization, so it always gets the latter.
 */
@Component
public class TrustedDeviceLimits {

    /** The limit each organization sets for its own users. */
    private final CredentialService credentials;

    /** The platform limit, owned by Backoffice. */
    private final TrustedDeviceLimitProvider platform;

    /**
     * Creates the resolver.
     *
     * @param credentialService the limit each organization sets
     * @param platformLimit the platform limit
     */
    public TrustedDeviceLimits(CredentialService credentialService, TrustedDeviceLimitProvider platformLimit) {
        this.credentials = credentialService;
        this.platform = platformLimit;
    }

    /**
     * Resolves the limit of a user.
     *
     * @param userId the user
     * @return the maximum of devices; 0 means the feature is off
     */
    public int maxDevices(UUID userId) {
        return credentials.organizationTrustedDevicesLimit(userId).orElseGet(platform::maxDevices);
    }
}
