package ar.edu.utn.frc.tup.p4.usersservice.privacy.retention;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ProfileBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Privacy profile of an organization (or of the platform): the responsible
 * party, address, data contact and the optional AAIP registration. When the
 * registration is empty the legend says the base is not registered (pending).
 */
@Service
public class PrivacyProfileService {

    /** Text shown while the AAIP registration is pending. */
    public static final String AAIP_PENDING =
            "Base no inscripta en el Registro de la AAIP (tramite pendiente)";

    /** Roles of the responsible party. */
    private static final Set<String> ROLES = Set.of("CONTROLLER", "PROCESSOR");

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate JDBC access
     * @param auditService audit chains
     * @param timeSource   clock
     */
    public PrivacyProfileService(JdbcTemplate jdbcTemplate, PrivacyAuditService auditService,
                                 Clock timeSource) {
        this.jdbc = jdbcTemplate;
        this.audit = auditService;
        this.clock = timeSource;
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @return the profile, or a fallback built from the organization name
     */
    @Transactional(readOnly = true)
    public ProfileResponse get(String scopeKey) {
        List<ProfileResponse> rows = jdbc.query("SELECT role, legal_name, address, data_contact, "
                + "aaip_registration FROM privacy_profiles WHERE scope_key = ?",
                (rs, row) -> new ProfileResponse(rs.getString("role"), rs.getString("legal_name"),
                        rs.getString("address"), rs.getString("data_contact"),
                        rs.getString("aaip_registration")), scopeKey);
        if (!rows.isEmpty()) {
            return rows.get(0);
        }
        UUID organization = PrivacyScope.organization(scopeKey);
        String name = organization == null ? "UTN FRC" : jdbc.query(
                "SELECT name FROM organizations WHERE id = ?", (rs, row) -> rs.getString(1),
                organization.toString()).stream().findFirst().orElse("");
        return new ProfileResponse("CONTROLLER", name, "", "", null);
    }

    /**
     * @param profile a profile
     * @return the AAIP legend: the registration, or the pending notice
     */
    public static String aaipNotice(ProfileResponse profile) {
        return profile.aaipRegistration() == null || profile.aaipRegistration().isBlank()
                ? AAIP_PENDING : null;
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @param actorId  who changes it
     * @param body     the new profile
     * @return the stored profile
     */
    @Transactional
    public ProfileResponse put(String scopeKey, UUID actorId, ProfileBody body) {
        if (!ROLES.contains(body.role())) {
            throw ApiException.validation("role must be CONTROLLER or PROCESSOR");
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        String registration = body.aaipRegistration() == null || body.aaipRegistration().isBlank()
                ? null : body.aaipRegistration().trim();
        jdbc.update("INSERT INTO privacy_profiles (scope_key, role, legal_name, address, data_contact, "
                + "aaip_registration, updated_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE role = VALUES(role), legal_name = VALUES(legal_name), "
                + "address = VALUES(address), data_contact = VALUES(data_contact), "
                + "aaip_registration = VALUES(aaip_registration), updated_by = VALUES(updated_by), "
                + "updated_at = VALUES(updated_at), version = version + 1", scopeKey, body.role(),
                body.legalName(), body.address(), body.dataContact(), registration, actorId.toString(),
                now, now);
        audit.action(scopeKey, "PROFILE_CHANGED", actorId, null, scopeKey,
                "aaip=" + (registration == null ? "pending" : "registered"), null);
        return get(scopeKey);
    }
}
