package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SupportGrantStatusResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SupportGrantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Internal, service-authenticated current support grant lookup for O12 callers. */
@RestController
@RequestMapping("${app.api.private-path}/internal/support-grants")
@Tag(name = "Internal support grant validation")
public class InternalSupportGrantController {

    /** Scope required on the calling service token. */
    private static final String READ_SCOPE = "users.support-grants.read";

    /** Grant lookup use cases. */
    private final SupportGrantService grants;

    /** @param grantService persisted support-grant authority */
    public InternalSupportGrantController(SupportGrantService grantService) {
        this.grants = grantService;
    }

    /**
     * Checks the grant using the actor and organization injected by the gateway.
     * @param caller authenticated service identity and organization context
     * @param delegatedUserId trusted platform actor forwarded by the gateway
     * @return current grant or uniform 404
     */
    @GetMapping("/active")
    @PreAuthorize("hasRole('MS') and hasAuthority('" + READ_SCOPE + "')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = READ_SCOPE, serviceScopes = {READ_SCOPE})
    @Operation(summary = "Checks the current delegated support grant")
    public ResponseEntity<SupportGrantStatusResponse> current(
            @AuthenticationPrincipal GatewayPrincipal caller,
            @RequestHeader(name = IdentityHeaders.DELEGATED_USER, required = false) String delegatedUserId) {
        if (caller == null || !caller.isService() || delegatedUserId == null
                || caller.organizationId() == null) {
            throw ApiException.routeNotFound();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(SupportGrantStatusResponse.from(
                        grants.currentPermissionGrant(parse(delegatedUserId), caller.organizationId())));
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // Malformed context deliberately maps to a uniform 404.
    private static UUID parse(String value) {
        try {
            return UUID.fromString(value);
        } catch (RuntimeException exception) {
            throw ApiException.routeNotFound();
        }
    }
}
