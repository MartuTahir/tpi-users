package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RetiredLegajos;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Answers registration: a student number retired in an organization is never reused there. */
@SuppressWarnings({"PMD.CommentSize"})
@Component
public final class RetiredLegajoCheck implements RetiredLegajos {

    /** The retired numbers. */
    private final IdentitySealer sealer;

    /** @param identitySealer the retired numbers */
    public RetiredLegajoCheck(IdentitySealer identitySealer) {
        this.sealer = identitySealer;
    }

    @Override
    public boolean isRetired(UUID organizationId, String legajo) {
        return legajo != null && !legajo.isBlank()
                && sealer.isRetired(PrivacyScope.key(organizationId), legajo);
    }
}
