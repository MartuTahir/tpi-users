package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.RevealBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.RevealedIdentityResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.SealedIdentityService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Reveal of sealed identities, in the organization and in the platform. The
 * scope of the caller decides which sealed identities it can reach; the
 * permission interceptor of the privacy routes checks the effective
 * permission and the organization header.
 */
@RestController
@RequestMapping("${app.api.private-path}")
@Tag(name = "Privacy: sealed identity")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class SealedIdentityController {

    /** Legacy role the permissions replace. */
    private static final String ADMIN = "ADMIN";

    /** Reveal service. */
    private final SealedIdentityService sealed;

    /** @param sealedIdentityService reveal service */
    public SealedIdentityController(SealedIdentityService sealedIdentityService) {
        this.sealed = sealedIdentityService;
    }

    /**
     * @param principal the organization administrator
     * @param userId    the anonymized account
     * @param body      cause and confirmation (typed scope: the user id)
     * @return the identity and the end of its term
     */
    @PostMapping("/admin/privacy/sealed-identities/{userId}/reveal")
    @RequirePermission(value = UsersPermissions.SEALED_IDENTITY_REVEAL, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Reveal the sealed identity of an anonymized account of the organization")
    public RevealedIdentityResponse revealInOrganization(@AuthenticationPrincipal GatewayPrincipal principal,
                                                         @PathVariable UUID userId,
                                                         @Valid @RequestBody RevealBody body) {
        return sealed.reveal(PrivacyCallers.actor(principal), userId, body.cause(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the platform administrator
     * @param userId    the anonymized account
     * @param body      cause and confirmation (typed scope: the user id)
     * @return the identity and the end of its term
     */
    @PostMapping("/platform/privacy/sealed-identities/{userId}/reveal")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Reveal the sealed identity of an anonymized platform account")
    public RevealedIdentityResponse revealInPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                     @PathVariable UUID userId,
                                                     @Valid @RequestBody RevealBody body) {
        return sealed.reveal(PrivacyCallers.actor(principal), userId, body.cause(),
                PrivacyCallers.confirmation(body.confirmation()));
    }
}
