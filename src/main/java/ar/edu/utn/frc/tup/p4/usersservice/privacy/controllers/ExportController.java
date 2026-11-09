package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ElevationBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyEventsListener;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.export.AccessExportService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The access export: the person downloads the ZIP of their ACCESS request
 * (strong confirmation), and each service uploads its part through the
 * internal endpoint with the {@code users.privacy-export.write} scope.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.PreserveStackTrace"})
@RestController
@RequestMapping("${app.api.private-path}")
@Tag(name = "Privacy: access export")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class ExportController {

    /** Scope the services need to upload a part. */
    public static final String EXPORT_WRITE = "users.privacy-export.write";

    /** Only a person, never a service identity. */
    private static final String PERSON = "principal.isPerson()";

    /** Export service. */
    private final AccessExportService exports;

    /** Validates the parts. */
    private final ObjectMapper mapper;

    /**
     * @param exportService export service
     * @param objectMapper  validates the parts
     */
    public ExportController(AccessExportService exportService, ObjectMapper objectMapper) {
        this.exports = exportService;
        this.mapper = objectMapper;
    }

    /**
     * @param principal the person
     * @param id        their ACCESS request
     * @param body      the strong confirmation
     * @return the ZIP, available for 7 days after the export was built
     */
    @PostMapping("/me/data-requests/{id}/export")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Download the ZIP of my access request (password and second factor)")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal GatewayPrincipal principal,
                                           @PathVariable UUID id, @Valid @RequestBody ElevationBody body) {
        byte[] zip = exports.download(principal.id(), id, PrivacyCallers.confirmation(body.confirmation()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"access-" + id + ".zip\"")
                .contentType(MediaType.parseMediaType("application/zip")).body(zip);
    }

    /**
     * @param caller    the calling service
     * @param execution the export execution
     * @param service   the service the part belongs to (must be the caller)
     * @param part      the part, a JSON document
     * @return 204 when stored
     */
    @PutMapping("/internal/privacy/executions/{execution}/export-parts/{service}")
    @PreAuthorize("hasAuthority('" + EXPORT_WRITE + "')")
    @RequirePermission(value = EXPORT_WRITE, serviceScopes = {EXPORT_WRITE})
    @Operation(summary = "A service uploads its part of an access export")
    public ResponseEntity<Void> uploadPart(@AuthenticationPrincipal GatewayPrincipal caller,
                                           @PathVariable UUID execution, @PathVariable String service,
                                           @RequestBody byte[] part) {
        String who = caller == null || !caller.isService() ? null
                : PrivacyEventsListener.normalize(caller.serviceId());
        var expected = exports.expectedServices(execution);
        if (who == null || !who.equals(PrivacyEventsListener.normalize(service)) || expected.isEmpty()
                || !expected.get().contains(who) || "users".equals(who)) {
            throw ApiException.routeNotFound();
        }
        try {
            mapper.readTree(part);
        } catch (java.io.IOException e) {
            throw ApiException.validation("The part must be a JSON document");
        }
        exports.receivePart(execution, who, part);
        return ResponseEntity.noContent().build();
    }
}
