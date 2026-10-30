package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Private admission protocol outside the gateway's /api namespace. */
@RestController
public class SessionAdmissionController {
    /** Exact SID and family state, never a positive cache. */
    private final TokenStore tokens;
    /** Committed authority, independent of a caller's JPA snapshot. */
    private final SessionAuthority authority;

    /**
     * @param store session state
     * @param ledger SQL authority
     */
    public SessionAdmissionController(TokenStore store, SessionAuthority ledger) {
        this.tokens = store;
        this.authority = ledger;
    }

    /**
     * @param userId signed token subject
     * @param sid signed token session id
     * @return versioned response; infrastructure failures remain non-successful
     */
    @GetMapping("/internal/session-admission/v1/{userId}/{sid}")
    public Admission admit(@PathVariable UUID userId, @PathVariable String sid) {
        boolean active = tokens.findSession(userId, sid)
                .filter(session -> session.familyId() == null || !tokens.isFamilyRevoked(session.familyId()))
                .filter(session -> session.epoch() >= 0 && authority.current(userId) == session.epoch())
                .isPresent();
        return new Admission(1, active);
    }

    /**
     * @param version wire protocol version
     * @param active whether this exact session is currently authoritative
     */
    public record Admission(int version, boolean active) { }
}
