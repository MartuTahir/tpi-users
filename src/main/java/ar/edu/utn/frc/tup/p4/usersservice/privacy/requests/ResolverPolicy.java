package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.LastOrgAdminRule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Who resolves a request (section 5.3 of the plan). The tier is fixed when the
 * request is created and never escalates: an overdue request, or one whose
 * organization has no resolver left, stays where it is.
 *
 * <ul>
 *   <li>Student, professor, staff: the resolvers of their organization.</li>
 *   <li>Organization admin: platform super admins.</li>
 *   <li>Platform account that is not a super admin: super admins.</li>
 *   <li>Super admin: any other super admin (one approval is enough).</li>
 * </ul>
 *
 * <p>An organization resolver is a qualified holder of the organization admin
 * pack, with role ADMIN, that holds {@code users.data-requests.resolve}.
 * Nobody ever resolves their own request.</p>
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Service
public class ResolverPolicy {

    /** Permission of an organization resolver. */
    public static final String ORG_RESOLVE = "users.data-requests.resolve";

    /** Permission of a platform resolver. */
    public static final String PLATFORM_RESOLVE = "platform.data-requests.resolve";

    /** Reason code when an organization admin files a request. */
    public static final String REQUESTER_IS_ORG_ADMIN = "REQUESTER_IS_ORG_ADMIN";

    /** Reason code when a platform account that is not a super admin files one. */
    public static final String REQUESTER_NOT_SUPER_ADMIN = "REQUESTER_NOT_SUPER_ADMIN";

    /** Reason code when a super admin files one. */
    public static final String REQUESTER_IS_SUPER_ADMIN = "REQUESTER_IS_SUPER_ADMIN";

    /** Organization admin pack holders. */
    private final AdministratorGuard administrators;

    /** Effective permissions. */
    private final EffectivePermissionService permissions;

    /** JDBC access for the platform queries. */
    private final JdbcTemplate jdbc;

    /**
     * The tier of a request and why.
     *
     * @param tier   who resolves
     * @param reason code explaining a non-organization tier, or null
     */
    public record Classification(ResolutionTier tier, String reason) { }

    /**
     * @param adminGuard  organization admin pack holders
     * @param permissionService effective permissions
     * @param jdbcTemplate JDBC access
     */
    public ResolverPolicy(AdministratorGuard adminGuard,
                          EffectivePermissionService permissionService,
                          JdbcTemplate jdbcTemplate) {
        this.administrators = adminGuard;
        this.permissions = permissionService;
        this.jdbc = jdbcTemplate;
    }

    /**
     * @param requester the person who files the request
     * @return the tier, fixed for the life of the request
     */
    @Transactional(readOnly = true)
    public Classification classify(User requester) {
        if (requester.getOrganizationId() == null) {
            return isSuperAdmin(requester.getId())
                    ? new Classification(ResolutionTier.PLATFORM_PEER, REQUESTER_IS_SUPER_ADMIN)
                    : new Classification(ResolutionTier.PLATFORM, REQUESTER_NOT_SUPER_ADMIN);
        }
        boolean orgAdmin = administrators.states(requester.getOrganizationId()).stream()
                .anyMatch(state -> state.accountId().equals(requester.getId()) && state.qualifies());
        return orgAdmin ? new Classification(ResolutionTier.PLATFORM, REQUESTER_IS_ORG_ADMIN)
                : new Classification(ResolutionTier.ORGANIZATION, null);
    }

    /**
     * Everybody who may resolve the request, never the requester.
     *
     * @param request the request
     * @return the resolver ids (empty when nobody is available)
     */
    @Transactional(readOnly = true)
    public List<UUID> resolvers(DataRequest request) {
        List<UUID> candidates = request.tier() == ResolutionTier.ORGANIZATION
                ? organizationCandidates(request.organizationId()) : platformCandidates();
        String permission = request.tier() == ResolutionTier.ORGANIZATION ? ORG_RESOLVE : PLATFORM_RESOLVE;
        return candidates.stream().filter(id -> !id.equals(request.userId()))
                .filter(id -> holds(id, permission)).toList();
    }

    /**
     * Evaluated again on every action: eligibility is never cached.
     *
     * @param actorId the person acting
     * @param request the request
     * @return whether the actor may resolve it
     */
    @Transactional(readOnly = true)
    public boolean mayResolve(UUID actorId, DataRequest request) {
        return !actorId.equals(request.userId()) && resolvers(request).contains(actorId);
    }

    /**
     * The administrators of a scope that effectively hold a permission now.
     *
     * @param scopeKey   organization id or PLATFORM
     * @param permission the permission they must hold
     * @param except     an account to leave out (the actor), or null
     * @return the account ids
     */
    @Transactional(readOnly = true)
    public List<UUID> holders(String scopeKey, String permission, UUID except) {
        UUID organizationId = ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope
                .organization(scopeKey);
        List<UUID> candidates = organizationId == null ? platformCandidates()
                : organizationCandidates(organizationId);
        return candidates.stream().filter(id -> !id.equals(except)).filter(id -> holds(id, permission))
                .toList();
    }

    private List<UUID> organizationCandidates(UUID organizationId) {
        if (organizationId == null) {
            return List.of();
        }
        Set<UUID> admins = administrators.states(organizationId).stream()
                .filter(LastOrgAdminRule.AdminState::qualifies)
                .map(LastOrgAdminRule.AdminState::accountId)
                .collect(java.util.stream.Collectors.toSet());
        return jdbc.queryForList("SELECT id FROM users WHERE organization_id = ? AND role = ? "
                + "AND deleted_at IS NULL", String.class, organizationId.toString(), Role.ADMIN.name())
                .stream().map(UUID::fromString).filter(admins::contains).toList();
    }

    private List<UUID> platformCandidates() {
        return jdbc.queryForList("SELECT id FROM users WHERE organization_id IS NULL "
                + "AND deleted_at IS NULL AND account_status = 'ACTIVE'", String.class)
                .stream().map(UUID::fromString).toList();
    }

    /**
     * @param userId     the account
     * @param permission a permission code
     * @return whether the account effectively holds it right now
     */
    public boolean holds(UUID userId, String permission) {
        return permissions.snapshot(userId)
                .map(snapshot -> snapshot.permissions().contains(permission)).orElse(false);
    }

    /**
     * @param userId a platform account
     * @return whether it may resolve platform requests
     */
    public boolean holdsPlatformResolve(UUID userId) {
        return holds(userId, PLATFORM_RESOLVE);
    }

    private boolean isSuperAdmin(UUID userId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM user_pack_assignments a "
                + "JOIN permission_packs p ON p.id = a.pack_id WHERE a.user_id = ? "
                + "AND p.pack_key = 'PLATFORM_SUPER_ADMIN' AND p.organization_id IS NULL "
                + "AND p.deleted_at IS NULL", Integer.class, userId.toString());
        return count != null && count > 0;
    }
}
