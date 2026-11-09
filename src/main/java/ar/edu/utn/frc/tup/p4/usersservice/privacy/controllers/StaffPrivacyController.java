package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.DataRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.IntakeBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.evidence.EvidenceService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestViews;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.RequesterType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The department (professor, staff) logs a request a person made in writing.
 * Staff register and hand it over: they never resolve it. The deadline runs
 * from the declared reception, not from the moment it was loaded.
 */
@RestController
@RequestMapping("${app.api.private-path}/staff/privacy")
@Tag(name = "Privacy: intake")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class StaffPrivacyController {

    /** Lifecycle. */
    private final DataRequestService lifecycle;

    /** Response bodies. */
    private final DataRequestViews views;

    /** Double confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Accounts. */
    private final UserRepository users;

    /** Evidence files. */
    private final EvidenceService evidence;

    /**
     * @param lifecycleService lifecycle
     * @param viewBuilder      response bodies
     * @param strong           double confirmation
     * @param userRepository   accounts
     * @param evidenceService  evidence files
     */
    public StaffPrivacyController(DataRequestService lifecycleService, DataRequestViews viewBuilder,
                                  PrivacyStrongConfirmation strong, UserRepository userRepository,
                                  EvidenceService evidenceService) {
        this.evidence = evidenceService;
        this.lifecycle = lifecycleService;
        this.views = viewBuilder;
        this.confirmation = strong;
        this.users = userRepository;
    }

    /**
     * @param principal the staff member
     * @param body      the request and the strong confirmation
     * @param language  Accept-Language: the language of the notices
     * @return the logged request (RECEIVED: an admin verifies the identity)
     */
    @PostMapping("/data-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_INTAKE,
            legacyRoles = {"ADMIN", "GESTOR", "PROFESSOR"})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Log a request received in writing",
            description = "Registers and hands over; staff never resolve. The person must belong to "
                    + "the caller's organization. Needs password and a fresh second-factor code.")
    public DataRequestResponse intake(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @Valid @RequestBody IntakeBody body,
                                      @RequestHeader(value = "Accept-Language", required = false)
                                      String language) {
        if (body.userId().equals(principal.id())) {
            throw ApiException.validation("Ask for your own rights from your profile.");
        }
        boolean sameOrganization = users.findById(body.userId())
                .map(user -> principal.organizationId() != null
                        && principal.organizationId().equals(user.getOrganizationId()))
                .orElse(false);
        if (!sameOrganization) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                    "No such person in this organization.", Map.of());
        }
        DataRequestType type = PrivacyCallers.parse(DataRequestType.class, body.type(), "type", null);
        if (type == null) {
            throw ApiException.validation("type is required");
        }
        List<UUID> evidenceIds = EvidenceService.idsOf(body.evidenceIds(), null);
        evidence.requireUsable(evidenceIds, body.userId());
        confirmation.require(principal.id(), PrivacyScope.key(principal.organizationId()),
                PrivacyCallers.confirmation(body.confirmation()), null);
        DataRequest created = lifecycle.create(new DataRequestService.Create(body.userId(),
                principal.id(), type, PrivacyCallers.parse(RequesterType.class, body.requesterType(),
                "requester_type", RequesterType.SELF), DataRequestService.CHANNEL_STAFF,
                body.declaredReceivedAt(), PrivacyCallers.parse(
                PersonPrivacyController.ResponseChannel.class, body.responseChannel(),
                "response_channel", PersonPrivacyController.ResponseChannel.OFFICIAL_CHANNEL).name(),
                PrivacyCallers.locale(language),
                type == DataRequestType.ACCESS ? null : PrivacyCallers.joinKeys(body.scopeDataKeys()),
                body.reason(), body.contact()));
        evidence.attach(evidenceIds, created);
        return views.of(created, true);
    }
}
