package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PlatformSettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lets an ADMIN change platform-wide settings without a redeploy.
 */
@Tag(name = "Platform settings",
     description = "Switches an ADMIN changes at runtime. Every change is audited.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/admin/settings")
public class PlatformSettingsController {

    /** Successful response code shared by the operations. */
    private static final String HTTP_OK = "200";

    /** Reads and changes the settings. */
    private final PlatformSettingsService settings;

    /**
     * Creates the controller with its settings service.
     *
     * @param platformSettingsService settings application service
     */
    public PlatformSettingsController(PlatformSettingsService platformSettingsService) {
        this.settings = platformSettingsService;
    }

    /**
     * Returns whether students must link a Git provider to finish onboarding.
     * Subclasses overriding this endpoint must preserve its role authorization.
     *
     * @return the stored switch and who last wrote it
     */
    @Operation(summary = "Reads the git-link requirement (ADMIN)",
               description = """
                        The stored switch. A student's own `git_link_required` on `/me` is the
                        effective value: it is also false while no Git provider is configured.

                        The audit log only keeps the states a change replaced, so `updated_at` and
                        `updated_by` show who wrote the CURRENT value. For the seeded value nobody
                        has changed, `updated_by` is null and `updated_at` is when it was created.
                        `updated_by_name` is that ADMIN's full name, null when there is no author.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Returns `git_link_required`, `updated_at`, `updated_by`, `updated_by_name`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. The caller is not ADMIN.")
    @GetMapping("/git-link")
    @RequirePermission(value = "users.platform-settings.write", legacyRoles = {"ADMIN"})
    public GitLinkSettingResponse gitLink() {
        return settings.gitLink();
    }

    /**
     * Changes whether students must link a Git provider to finish onboarding.
     * Subclasses overriding this endpoint must preserve its role authorization.
     *
     * @param r the new value
     * @return the stored state after the change, including its author
     */
    @Operation(summary = "Changes the git-link requirement (ADMIN)",
               description = """
                        Takes effect immediately, no redeploy. When it turns off, a student who
                        finished the tour but never linked leaves onboarding on their next `/me`.
                        Students who already finished onboarding are not affected either way.
                        The change is recorded in the audit log (`PLATFORM_SETTINGS`).""")
    @ApiResponse(responseCode = HTTP_OK,
                 description = "Changed. Returns the stored `git_link_required`, `updated_at`, `updated_by`, `updated_by_name`.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. `git_link_required` is missing or null.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. The caller is not ADMIN.")
    @ApiResponse(responseCode = "409", description = "`type`: `conflict`. Another change was saved first; reload and retry.")
    @PutMapping("/git-link")
    @RequirePermission(value = "users.platform-settings.write", legacyRoles = {"ADMIN"})
    public GitLinkSettingResponse changeGitLink(@Valid @RequestBody GitLinkSetting r) {
        return settings.changeGitLinkRequired(r.gitLinkRequired());
    }
}
