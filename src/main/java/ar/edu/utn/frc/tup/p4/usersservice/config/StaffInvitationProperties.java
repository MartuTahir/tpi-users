package ar.edu.utn.frc.tup.p4.usersservice.config;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@ConfigurationProperties(prefix = "users.invitations.staff")
public record StaffInvitationProperties(
        @DefaultValue("P7D") Duration ttl,
        Map<Role, Boolean> institutionalEmailRequired,
        List<String> allowedInviters) {

    public StaffInvitationProperties {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("users.staff-invitations.ttl must be positive");
        }
        institutionalEmailRequired = institutionalEmailRequired == null ? Map.of() : Map.copyOf(institutionalEmailRequired);
        allowedInviters = allowedInviters == null ? List.of() : List.copyOf(allowedInviters);
    }

    public StaffInvitationProperties() {
        this(Duration.ofHours(168), Map.of(), List.of());
    }

    public boolean institutionalEmailRequired(Role role) {
        return institutionalEmailRequired.getOrDefault(role, role == Role.ADMIN || role == Role.GESTOR || role == Role.PROFESSOR);
    }

    public boolean targetEnabled(Role inviter, Role target) {
        return allowedInviters.isEmpty() || allowedInviters.contains(inviter.name() + ":" + target.name());
    }
}
