package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.PersonHit;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.people.PeopleSearchService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Search of people for the staff who log a request received in writing.
 * The general user list shows a professor or manager only staff accounts,
 * so the intake needs its own, narrower door.
 */
@RestController
@RequestMapping("${app.api.private-path}/staff/privacy")
@Tag(name = "Privacy: intake")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class PeopleSearchController {

    /** People search. */
    private final PeopleSearchService people;

    /** @param peopleSearchService people search */
    public PeopleSearchController(PeopleSearchService peopleSearchService) {
        this.people = peopleSearchService;
    }

    /**
     * @param principal the staff member
     * @param q         part of a name or e-mail, or an exact student number
     *                  (2 to 60 characters)
     * @param page      zero-based page
     * @param size      page size (default 10, at most 20)
     * @return the active members of the caller's organization that match
     */
    @GetMapping("/people")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_INTAKE, legacyRoles = {"ADMIN", "GESTOR", "PROFESSOR"})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Find a person of the organization to log a request received in writing",
            description = "Active members of the caller's organization only. Returns user_id, display_name, "
                    + "masked_email, legajo and role. Every search is logged with its result count.")
    public CollectionPageResponse<PersonHit> search(@AuthenticationPrincipal GatewayPrincipal principal,
                                                    @RequestParam String q,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "10") int size) {
        if (principal.organizationId() == null) {
            throw ApiException.accessDenied();
        }
        return people.search(principal.organizationId(), principal.id(), q, page, size);
    }
}
