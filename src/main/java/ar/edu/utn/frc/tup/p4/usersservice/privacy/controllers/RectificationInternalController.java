package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyEventsListener;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.rectification.RectificationService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The services fetch the values of a rectification here, by request id: the
 * values never travel in an event. Only a service the open rectification waits
 * for gets its own items (data keys that start with its name).
 */
@RestController
@RequestMapping("${app.api.private-path}/internal/privacy")
@Tag(name = "Privacy: rectification")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class RectificationInternalController {

    /** Scope the services need. */
    public static final String RECTIFICATION_READ = "users.privacy-rectification.read";

    /** Rectifications. */
    private final RectificationService rectifications;

    /** @param service rectifications */
    public RectificationInternalController(RectificationService service) {
        this.rectifications = service;
    }

    /**
     * @param caller    the calling service
     * @param requestId the rectification request
     * @return the items of the caller with their new values
     */
    @GetMapping("/rectifications/{requestId}")
    @PreAuthorize("hasAuthority('" + RECTIFICATION_READ + "')")
    @RequirePermission(value = RECTIFICATION_READ, serviceScopes = {RECTIFICATION_READ})
    @Operation(summary = "Items a service must apply for a rectification, with their values")
    public ResponseEntity<List<Map<String, Object>>> items(@AuthenticationPrincipal GatewayPrincipal caller,
                                                           @PathVariable UUID requestId) {
        String who = caller == null || !caller.isService() ? null
                : PrivacyEventsListener.normalize(caller.serviceId());
        if (who == null || "users".equals(who)) {
            throw ApiException.routeNotFound();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(rectifications.itemsFor(requestId, who).orElseThrow(ApiException::routeNotFound));
    }
}
