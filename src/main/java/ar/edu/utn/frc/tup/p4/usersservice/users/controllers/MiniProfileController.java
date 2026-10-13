package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MiniProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.MiniProfileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** The profile card of another account, open to every signed-in person. */
@Tag(name = "Mini profile", description = "The profile card of another account.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
public class MiniProfileController {

    /** Builds the card. */
    private final MiniProfileService miniProfiles;

    /** @param miniProfileService builds the card */
    public MiniProfileController(MiniProfileService miniProfileService) {
        this.miniProfiles = miniProfileService;
    }

    /**
     * Returns the card of an active account.
     *
     * @param id the account whose card is requested
     * @return name, GitHub username, avatar, banner and description
     */
    @Operation(summary = "Another person's profile card",
            description = """
                    The minimum a signed-in person may see of someone else: name, GitHub username,
                    avatar, banner and the short description. Any role may call it, STUDENT
                    included - that is what separates it from `GET /profile/{id}`, which stays
                    closed to a STUDENT. It never returns e-mail, legajo, account status or
                    access dates, whoever asks. `avatar_url` and `banner_url` are presigned and
                    valid for one hour: do not keep them past that. A service token needs the
                    `users.profile.read` scope.""")
    @ApiResponse(responseCode = "200", description = "The card; absent fields are `null`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. A service token "
            + "without the `users.profile.read` scope.")
    @ApiResponse(responseCode = "404", description = "`type`: `route-not-found`. The account does "
            + "not exist, is deactivated or is not active yet; the three answer alike.")
    // Same gate as GET /profile/{id}: a person, or a service with the scope.
    @PreAuthorize("principal.isPerson() or hasAuthority('users.profile.read')")
    @GetMapping("/profile/{id}/mini")
    public MiniProfileResponse miniProfile(@PathVariable UUID id) {
        return miniProfiles.find(id);
    }
}
