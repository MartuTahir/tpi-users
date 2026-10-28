package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OtherProfileDetailsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.ProfileDetailsLookupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The extended profile of another account, for ADMIN, GESTOR and PROFESSOR. */
@Tag(name = "Profile details", description = "The extended profile of another account, scoped to the caller.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
public class ProfileDetailsLookupController {

    /** Decides what each role sees. */
    private final ProfileDetailsLookupService lookup;

    /** @param profileDetailsLookupService decides what each role sees */
    public ProfileDetailsLookupController(ProfileDetailsLookupService profileDetailsLookupService) {
        this.lookup = profileDetailsLookupService;
    }

    /**
     * Returns the extended profile of another account.
     *
     * @param p the authenticated caller
     * @param id the account id or its public reference
     * @return the data the caller's role may see
     */
    @Operation(summary = "Another account's extended profile, scoped to the caller's role",
            description = """
                    `{id}` is the account id or its `public_ref`. Read only: nothing here edits
                    another account. Every caller allowed in gets `country`, `city`, `time_zone`,
                    `description`, `workplace`, `social_links` and `email_visible_to_course`.
                    `email` is `null` unless the caller is an ADMIN, or a GESTOR and the person
                    made it visible; a PROFESSOR never gets it. `first_access_at` and
                    `last_access_at` are ADMIN only and `null` for everyone else. Fields the
                    account never set are `null` (an empty list for `social_links`); the call is
                    never a 404 for that.""")
    @ApiResponse(responseCode = "200", description = "The extended profile, scoped to the caller's role.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. A STUDENT caller, a "
            + "service token, or an account that does not exist.")
    @PreAuthorize("principal.isPerson()")
    @GetMapping("/profile/{id}/details")
    public OtherProfileDetailsResponse details(@AuthenticationPrincipal GatewayPrincipal p,
                                               @PathVariable String id) {
        return lookup.find(p.id(), id);
    }
}
