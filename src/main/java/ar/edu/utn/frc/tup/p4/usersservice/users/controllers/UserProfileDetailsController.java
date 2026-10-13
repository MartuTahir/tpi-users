package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UpdateUserProfileDetailsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserProfileDetailsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserProfileDetailsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * HU #4075 - the caller's own extended profile (country, city, time zone,
 * e-mail visibility to the course, first/last access). A profile operation,
 * not a gate exit: the full account gates apply, same as the git-link list.
 */
@Tag(name = "Profile details", description = "The caller's own extended profile data (HU #4075).")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/me/profile-details")
public class UserProfileDetailsController {

    /** Applies extended-profile persistence and validation. */
    private final UserProfileDetailsService profileDetails;

    /** @param userProfileDetailsService extended-profile application service */
    public UserProfileDetailsController(UserProfileDetailsService userProfileDetailsService) {
        this.profileDetails = userProfileDetailsService;
    }

    /**
     * Reads the caller's extended profile, defaulted when never set.
     *
     * @param p authenticated caller
     * @return the extended profile
     */
    @Operation(summary = "The caller's extended profile",
            description = "Never 404: a field the caller never set comes back as `null` "
                    + "(`false` for emailVisibleToCourse).")
    @ApiResponse(responseCode = "200", description = "The extended profile, defaulted when unset.")
    @GetMapping
    public UserProfileDetailsResponse get(@AuthenticationPrincipal GatewayPrincipal p) {
        return profileDetails.get(requirePerson(p));
    }

    /**
     * Applies a partial update to the caller's extended profile.
     *
     * @param p authenticated caller
     * @param body the fields to change; a {@code null} field is left unchanged
     * @return the extended profile after the update
     */
    @Operation(summary = "Updates the caller's extended profile",
            description = "Partial update: a field left out (or `null`) keeps its current value. "
                    + "Creates the row on first use. `description` is a free-text short bio, "
                    + "up to 250 characters. `city` and `description` are plain text: extra "
                    + "whitespace is trimmed, HTML tags are rejected, and sending a blank value "
                    + "clears the field. `workplace` follows the same rules, up to 100 characters. "
                    + "`social_links` replaces the list: at most 4 addresses. One per LinkedIn, GitHub "
                    + "and Instagram profile, plus one website of any http(s) address "
                    + "(it may repeat a profile). A value without a scheme is stored as https. "
                    + "An empty list clears them.")
    @ApiResponse(responseCode = "200", description = "The extended profile after the update.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation` - invalid country or time "
            + "zone, text too long, HTML in a text field, or more than one link per "
            + "network or website. Nothing is saved.")
    @PatchMapping
    public UserProfileDetailsResponse update(@AuthenticationPrincipal GatewayPrincipal p,
                                             @Valid @RequestBody UpdateUserProfileDetailsRequest body) {
        return profileDetails.update(requirePerson(p), body);
    }

    /**
     * 403, not 401: the identity is present but of the wrong kind (a service
     * token has no profile to read or edit). Same rule as GitProviderLinkController.
     *
     * @param p gateway principal to validate
     * @return identifier of the authenticated person
     */
    private UUID requirePerson(GatewayPrincipal p) {
        if (p == null || !p.isPerson() || p.id() == null) {
            throw ApiException.accessDenied();
        }
        return p.id();
    }
}
