package ar.edu.utn.frc.tup.p4.usersservice.config;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Staff invitation policy settings bound from {@code users.invitations.staff}. */
@ConfigurationProperties(prefix = "users.invitations.staff")
public class StaffInvitationProperties {

    /** Default staff invitation lifetime in hours. */
    private static final long DEFAULT_TTL_HOURS = 168;

    /** Maximum lifetime for an issued invitation. */
    private final Duration invitationTtl;
    /** Per-role institutional address requirements. */
    private final Map<Role, Boolean> roleEmailRequirements;
    /** Configured actor-to-target pairs that may narrow the fixed matrix. */
    private final List<String> allowedInviters;

    /**
     * Binds and validates the configured invitation policy.
     * @param configuredTtl maximum invitation lifetime
     * @param configuredRoleEmailRequirements per-role address requirements
     * @param inviterPairs optional pairs that narrow the built-in actor matrix
     */
    @ConstructorBinding
    public StaffInvitationProperties(@Name("ttl") @DefaultValue("P7D") Duration configuredTtl,
                                     @Name("institutional-email-required")
                                     Map<Role, Boolean> configuredRoleEmailRequirements,
                                     @Name("allowed-inviters") List<String> inviterPairs) {
        if (configuredTtl == null || configuredTtl.isZero() || configuredTtl.isNegative()) {
            throw new IllegalArgumentException("users.staff-invitations.ttl must be positive");
        }
        this.invitationTtl = configuredTtl;
        this.roleEmailRequirements = configuredRoleEmailRequirements == null
                ? Map.of() : Map.copyOf(configuredRoleEmailRequirements);
        this.allowedInviters = inviterPairs == null ? List.of() : List.copyOf(inviterPairs);
    }

    /** Creates the default invitation policy. */
    public StaffInvitationProperties() {
        this(Duration.ofHours(DEFAULT_TTL_HOURS), Map.of(), List.of());
    }

    /** @return configured maximum invitation lifetime */
    public Duration ttl() {
        return invitationTtl;
    }

    /**
     * Returns whether the role requires an institutional address.
     * @param role role being invited
     * @return whether the role requires the address policy
     */
    public boolean institutionalEmailRequired(Role role) {
        return roleEmailRequirements.getOrDefault(role,
                role == Role.ADMIN || role == Role.GESTOR || role == Role.PROFESSOR);
    }

    /**
     * Returns whether configuration enables this actor and target pair.
     * @param inviter role initiating the invitation
     * @param target role receiving the invitation
     * @return whether the configured pair is enabled
     */
    public boolean targetEnabled(Role inviter, Role target) {
        return allowedInviters.isEmpty() || allowedInviters.contains(inviter.name() + ":" + target.name());
    }
}
