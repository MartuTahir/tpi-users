package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountInvitationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformAccountInviteRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitationPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccountKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Invitations to register a platform account. The operator supplies the address and the packs; the
 * invitee supplies the name and the password when they open the link.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class PlatformAccountInvitationService {

    /** States of an invitation that can still be redeemed. */
    private static final List<StaffInvitationState> PENDING_STATES = List.of(StaffInvitationState.ISSUED,
            StaffInvitationState.REGISTERING, StaffInvitationState.OTP_PENDING);

    /** Computes effective permissions for platform operators. */
    private final EffectivePermissionService permissionCalculator;

    /** Issues the invitation and its mail. */
    private final WhitelistService whitelist;

    /** Invitation lifecycle. */
    private final StaffInvitationTokenService tokens;

    /** Invitation persistence. */
    private final StaffInvitationRepository invitations;

    /** Packs carried by invitations. */
    private final StaffInvitationPackRepository invitationPacks;

    /** Platform and organization permission packs. */
    private final PermissionPackRepository packs;

    /**
     * Creates the service.
     *
     * @param effectivePermissionService effective permission calculator
     * @param whitelistService issues the invitation and its mail
     * @param invitationTokens invitation lifecycle
     * @param invitationRepository invitation persistence
     * @param invitationPackRepository packs carried by invitations
     * @param packRepository permission packs
     */
    public PlatformAccountInvitationService(EffectivePermissionService effectivePermissionService,
                                            WhitelistService whitelistService,
                                            StaffInvitationTokenService invitationTokens,
                                            StaffInvitationRepository invitationRepository,
                                            StaffInvitationPackRepository invitationPackRepository,
                                            PermissionPackRepository packRepository) {
        this.permissionCalculator = effectivePermissionService;
        this.whitelist = whitelistService;
        this.tokens = invitationTokens;
        this.invitations = invitationRepository;
        this.invitationPacks = invitationPackRepository;
        this.packs = packRepository;
    }

    /**
     * Invites a person to register a platform account.
     *
     * @param actorId authenticated platform operator
     * @param request address and packs
     * @return the pending invitation
     */
    @Transactional
    public PlatformAccountInvitationResponse invite(UUID actorId, PlatformAccountInviteRequest request) {
        Set<String> held = requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_WRITE);
        Set<UUID> packIds = new LinkedHashSet<>(request.packIdsOrEmpty());
        if (!packIds.isEmpty() && !held.contains(UsersPermissions.PLATFORM_ACCESS_WRITE)) {
            throw ApiException.accessDenied();
        }
        List<PermissionPack> chosen = packIds.stream().map(id -> platformPack(id, held)).toList();
        StaffInvitation invitation = whitelist.issuePlatformAccountInvitation(actorId, request.email());
        // A new invitation replaces the previous one, so its packs are the ones that count.
        invitationPacks.saveAll(chosen.stream()
                .map(pack -> StaffInvitationPack.of(invitation.getId(), pack.getId())).toList());
        return response(invitation, packIds.stream().toList());
    }

    /**
     * Lists the platform invitations that can still be redeemed.
     *
     * @param actorId authenticated platform operator
     * @return pending invitations, newest first
     */
    @Transactional(readOnly = true)
    public List<PlatformAccountInvitationResponse> pending(UUID actorId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_READ);
        List<StaffInvitation> found = invitations.findPlatformByStateIn(PENDING_STATES);
        Map<UUID, List<UUID>> packsByInvitation = invitationPacks
                .findByInvitationIdIn(found.stream().map(StaffInvitation::getId).toList()).stream()
                .collect(Collectors.groupingBy(StaffInvitationPack::getInvitationId,
                        Collectors.mapping(StaffInvitationPack::getPackId, Collectors.toList())));
        return found.stream()
                .map(invitation -> response(invitation, packsByInvitation.getOrDefault(invitation.getId(), List.of())))
                .toList();
    }

    /**
     * Sends a pending invitation again, with a new link.
     *
     * @param actorId authenticated platform operator
     * @param invitationId pending invitation
     */
    @Transactional
    public void resend(UUID actorId, UUID invitationId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_WRITE);
        whitelist.resendPlatformAccountInvitation(invitationId);
    }

    /**
     * Revokes a pending invitation, so its link stops working.
     *
     * @param actorId authenticated platform operator
     * @param invitationId pending invitation
     */
    @Transactional
    public void revoke(UUID actorId, UUID invitationId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ACCOUNT_WRITE);
        StaffInvitation invitation = tokens.findById(invitationId)
                .filter(found -> found.getOrganizationId() == null)
                .orElseThrow(ApiException::routeNotFound);
        tokens.revokeById(invitation.getId());
    }

    // The pack must be a platform one, and the operator cannot give away more than they hold.
    private PermissionPack platformPack(UUID packId, Collection<String> held) {
        PermissionPack pack = packs.findById(packId).orElseThrow(ApiException::routeNotFound);
        if (pack.getHolderKind() != AccountKind.PLATFORM || pack.getOrganizationId() != null) {
            throw ApiException.validation("Only platform packs can be given to a platform account.");
        }
        if (!held.containsAll(pack.getPermissions())) {
            throw ApiException.accessDenied();
        }
        return pack;
    }

    private Set<String> requirePlatformPermission(UUID actorId, String permission) {
        EffectivePermissionService.Snapshot actor = permissionCalculator.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        if (actor.organizationId() != null || !actor.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
        return actor.permissions();
    }

    private static PlatformAccountInvitationResponse response(StaffInvitation invitation, List<UUID> packIds) {
        return new PlatformAccountInvitationResponse(invitation.getId(), invitation.getEmail(),
                invitation.getState().name(), packIds, invitation.getExpiresAt(), invitation.getCreatedAt());
    }
}
