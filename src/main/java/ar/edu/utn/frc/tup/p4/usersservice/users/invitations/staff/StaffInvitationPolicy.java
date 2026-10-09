package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/** Defines StaffInvitationPolicy for staff invitations. */
@Component
public class StaffInvitationPolicy {
    /** Fixed actor-to-target role matrix; configuration can only narrow it. */
    private static final Map<Role, Set<Role>> MATRIX = Map.of(
            Role.ADMIN, Set.of(Role.ADMIN, Role.GESTOR, Role.PROFESSOR),
            Role.GESTOR, Set.of(Role.GESTOR, Role.PROFESSOR));

    /** Stores the properties value. */
    private final StaffInvitationProperties properties;

    /**
     * Performs the StaffInvitationPolicy operation.
     * This implementation preserves the contract for subclasses.
     * @param invitationProperties the invitation policy configuration
     */
    public StaffInvitationPolicy(StaffInvitationProperties invitationProperties) {
        this.properties = invitationProperties;
    }

    /**
     * Performs the StaffInvitationPolicy operation.
     * This implementation preserves the contract for subclasses.
     */
    public StaffInvitationPolicy() {
        this(new StaffInvitationProperties());
    }

    /**
     * Performs the canInvite operation.
     * This implementation preserves the contract for subclasses.
     * @param inviter the inviter value
     * @param target the target value
     * @return the operation result
     */
    public boolean canInvite(Role inviter, Role target) {
        return canInvite(inviter, target, properties.targetEnabled(inviter, target));
    }

    /**
     * Checks the configured actor and target against the fixed role matrix.
     * This implementation preserves the contract for subclasses.
     * @param inviter the actor requesting an invitation
     * @param target the role receiving an invitation
     * @param configuredEnabled whether configuration allows this role pair
     * @return whether the actor may invite the target
     */
    public boolean canInvite(Role inviter, Role target, boolean configuredEnabled) {
        return configuredEnabled && MATRIX.getOrDefault(inviter, Set.of()).contains(target);
    }
}
