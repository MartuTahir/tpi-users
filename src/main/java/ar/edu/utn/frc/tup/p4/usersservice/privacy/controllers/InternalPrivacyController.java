package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.holds.RetentionHoldService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Read endpoints for the other services (machine to machine): the people
 * under an active retention hold, and the retention template an institution
 * applies. Each one needs its own service scope.
 */
@RestController
@RequestMapping("${app.api.private-path}/internal/privacy")
@Tag(name = "Privacy: internal")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class InternalPrivacyController {

    /** Scope to read the active holds. */
    public static final String HOLDS_READ = "users.retention-holds.read";

    /** Scope to read the retention template. */
    public static final String TEMPLATES_READ = "users.retention-templates.read";

    /** Holds. */
    private final RetentionHoldService holds;

    /** Templates. */
    private final RetentionTemplateService templates;

    /**
     * @param holdService     holds
     * @param templateService templates
     */
    public InternalPrivacyController(RetentionHoldService holdService, RetentionTemplateService templateService) {
        this.holds = holdService;
        this.templates = templateService;
    }

    /** @return the ids of the people under an active hold */
    @GetMapping("/retention-holds/active")
    @PreAuthorize("hasAuthority('" + HOLDS_READ + "')")
    @RequirePermission(value = HOLDS_READ, serviceScopes = {HOLDS_READ})
    @Operation(summary = "People under an active retention hold")
    public ResponseEntity<Map<String, List<String>>> activeHolds() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("user_ids", holds.activeUserIds()));
    }

    /**
     * @param institutionId organization id, or PLATFORM
     * @return the template published for the institution
     */
    @GetMapping("/retention-templates/{institutionId}/current")
    @PreAuthorize("hasAuthority('" + TEMPLATES_READ + "')")
    @RequirePermission(value = TEMPLATES_READ, serviceScopes = {TEMPLATES_READ})
    @Operation(summary = "Retention template an institution applies")
    public ResponseEntity<Object> currentTemplate(@PathVariable String institutionId) {
        String scope = PrivacyScope.PLATFORM.equals(institutionId) ? institutionId
                : UUID.fromString(institutionId).toString();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(templates.current(scope));
    }
}
