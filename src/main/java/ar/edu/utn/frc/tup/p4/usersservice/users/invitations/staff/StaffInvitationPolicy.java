package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

@Component
public class StaffInvitationPolicy {
    private static final Map<Role, Set<Role>> MATRIX = Map.of(
            Role.ADMIN, Set.of(Role.ADMIN, Role.GESTOR, Role.PROFESSOR),
            Role.GESTOR, Set.of(Role.GESTOR, Role.PROFESSOR));

    private final StaffInvitationProperties properties;

    public StaffInvitationPolicy(StaffInvitationProperties properties) {
        this.properties = properties;
    }

    public StaffInvitationPolicy() {
        this(new StaffInvitationProperties());
    }

    public boolean canInvite(Role inviter, Role target) {
        return canInvite(inviter, target, properties.targetEnabled(inviter, target));
    }

    /** Configuration is a deny-only layer and can never widen the fixed matrix. */
    public boolean canInvite(Role inviter, Role target, boolean configuredEnabled) {
        return configuredEnabled && MATRIX.getOrDefault(inviter, Set.of()).contains(target);
    }
}
