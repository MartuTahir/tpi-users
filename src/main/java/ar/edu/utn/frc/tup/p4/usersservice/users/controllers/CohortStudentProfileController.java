package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseCohortAccessClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseCohortAccessClient.Access;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Lets a cohort teacher read the profile of a student of that cohort. */
@SuppressWarnings("PMD.CommentSize")
@RestController
@RequestMapping("${app.api.private-path}")
@Tag(name = "Users")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class CohortStudentProfileController {
    /** Use case layer that builds the profile. */
    private final UserService users;
    /** Organization isolation. */
    private final OrganizationResourceGuard organizationGuard;
    /** Courses, the authority on who teaches and studies in a cohort. */
    private final CourseCohortAccessClient courses;

    /**
     * @param userService use case layer
     * @param resourceOrganizationGuard organization isolation
     * @param courseAccess Courses cohort relations
     */
    public CohortStudentProfileController(UserService userService,
                                          OrganizationResourceGuard resourceOrganizationGuard,
                                          CourseCohortAccessClient courseAccess) {
        this.users = userService;
        this.organizationGuard = resourceOrganizationGuard;
        this.courses = courseAccess;
    }

    /**
     * Returns name, email and student number of a student of a cohort the caller teaches.
     * @param p the authenticated caller
     * @param id the student account id or its public reference
     * @param cohortId the cohort both people belong to
     * @return the profile fields a cohort teacher may see
     */
    @Operation(summary = "Profile of a student of a cohort the caller teaches",
               description = """
                        Returns the public fields plus `email` and `legajo`; `account_status`, `role`
                        and `created_at` are `null`. The caller needs `users.cohort-student-profile.read`
                        and, on every call, Courses must confirm an active teaching assignment of the
                        caller in `{cohort_id}` and a STUDENT enrollment of `{id}` in the same cohort.
                        Any other pair answers 403.""")
    @ApiResponse(responseCode = "200", description = "Profile of the student.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. Not teaching the cohort, or the "
            + "account is not a student of it.")
    @ApiResponse(responseCode = "503", description = "Courses could not confirm the relation.")
    @GetMapping("/profile/{id}/cohorts/{cohortId}")
    @RequirePermission(UsersPermissions.COHORT_STUDENT_PROFILE_READ)
    public ProfileResponse profile(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable String id,
                                   @PathVariable UUID cohortId) {
        UUID target = users.resolveId(id);
        UUID organizationId = organizationGuard.requireReadableTarget(p, target);
        require(courses.teaches(organizationId, cohortId, p.id()));
        require(courses.studies(organizationId, cohortId, target));
        return users.cohortStudentProfile(organizationId, target);
    }

    private static void require(Access access) {
        if (access == Access.UNAVAILABLE) {
            throw ApiException.courseUnavailable();
        }
        if (access != Access.ALLOWED) {
            throw ApiException.accessDenied();
        }
    }
}
