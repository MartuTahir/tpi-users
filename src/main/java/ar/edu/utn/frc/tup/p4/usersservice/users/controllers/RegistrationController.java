package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ActivateAccountRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ResendCodeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffRegistrationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StudentRegistrationRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * REST controller for account registration and email activation endpoints.
 * Subclasses may safely extend this controller to customize registration behavior.
 */
// RF-USR-04, step 2: proof of email ownership. Activation is deliberately a
// POST: the email link points to a frontend screen that calls it, because
// institutional email scanners would consume a GET /activate?token= before
// the person arrived.
@Tag(name = "Registration",
     description = "Account registration and email verification. Anonymous: no token required.")
@RestController
@RequestMapping("${app.api.public-path}/registration")
public class RegistrationController {

    /** HTTP 200 response code literal. */
    private static final String RESPONSE_CODE_OK = "200";

    /** Service handling registration business logic. */
    private final RegistrationService registration;

    /**
     * Constructs a new registration controller.
     *
     * @param registrationService service handling registration logic
     */
    public RegistrationController(RegistrationService registrationService) {
        this.registration = registrationService;
    }

    /**
     * Self-registers a new student account.
     * Subclasses may override this method to customize registration behavior.
     *
     * @param r request containing student registration data
     */
    @Operation(summary = "Student self-registration",
               description = """
                        Requires a valid `invitationCode`: a student cannot register independently.

                        The account remains in `PENDING_EMAIL` and cannot be used until `/activate`
                        is called with the token from the link sent by email.""")
    @ApiResponse(responseCode = RESPONSE_CODE_OK,
            description = "Registration accepted. The activation link is sent by email.")
    @ApiResponse(responseCode = "403", description = """
            `type`: `email-not-whitelisted`. The email is not on the configured institutional
            domain (`users.registration.allowed-domains`).""")
    @ApiResponse(responseCode = "409", description = """
            `type`: `duplicate-email`. An ACTIVE account with that email already exists.
            Uniqueness applies to active rows, not historical ones: nothing is physically
            deleted (non-negotiable 6), so an email from a deactivated account can be reused.

            `type`: `duplicate-legajo`. An account already holds that legajo. Unlike
            the email, the legajo is unique across the whole history: a deactivated
            account keeps it, so it cannot be registered again.""")
    @PostMapping("/student")
    public void registerStudent(@Valid @RequestBody StudentRegistrationRequest r) {
        registration.registerStudent(r.firstNames(), r.lastNames(), r.legajo(), r.email(),
                r.password(), r.invitationCode(), r.termsVersion());
    }

    /**
     * Self-registers a new professor account based on whitelist.
     * Subclasses may override this method to customize registration behavior.
     *
     * @param r request containing professor registration data
     */
    @Operation(summary = "Professor self-registration",
               description = """
                        The email must be on the whitelist managed by an ADMIN or GESTOR.
                        Unlike a student, a professor does not join by invitation: someone must
                        authorize the email first.

                        `termsVersion` must be the current version returned by `/legal/terms`.""")
    @ApiResponse(responseCode = RESPONSE_CODE_OK,
            description = "Registration accepted. The activation link is sent by email.")
    @ApiResponse(responseCode = "403", description = "`type`: `email-not-whitelisted`.")
    @ApiResponse(responseCode = "409", description = "`type`: `duplicate-email`.")
    @PostMapping("/professor")
    public void registerProfessor(@Valid @RequestBody StaffRegistrationRequest r) {
        registration.registerProfessor(r.firstNames(), r.lastNames(), r.email(),
                r.password(), r.termsVersion());
    }

    /**
     * Self-registers a new manager account based on whitelist.
     * Subclasses may override this method to customize registration behavior.
     *
     * @param r request containing manager registration data
     */
    @Operation(summary = "Manager self-registration",
               description = """
                        The email must be on the whitelist as GESTOR, managed by an ADMIN or
                        GESTOR. Like a professor, a manager does not join by invitation: someone
                        must authorize the email first.

                        `termsVersion` must be the current version returned by `/legal/terms`.""")
    @ApiResponse(responseCode = RESPONSE_CODE_OK,
            description = "Registration accepted. The activation link is sent by email.")
    @ApiResponse(responseCode = "403", description = "`type`: `email-not-whitelisted`.")
    @ApiResponse(responseCode = "409", description = "`type`: `duplicate-email`.")
    @PostMapping("/gestor")
    public void registerManager(@Valid @RequestBody StaffRegistrationRequest r) {
        registration.registerManager(r.firstNames(), r.lastNames(), r.email(),
                r.password(), r.termsVersion());
    }

    /**
     * Activates an account using the verification token sent via email.
     * Subclasses may override this method to customize activation behavior.
     *
     * @param r activation request containing the link token
     */
    @Operation(summary = "Activates the account with the link token",
               description = """
                        **This is deliberately POST rather than GET.** The email link points to a
                        frontend screen, which calls this endpoint. Institutional email scanners
                        consume a `GET /activate?token=...` before the person can click it, leaving
                        the account activated, or the token consumed, before anyone opens it.

                        The token is NOT accompanied by the email: it already identifies the account,
                        and requiring both would create an enumeration channel.""")
    @ApiResponse(responseCode = RESPONSE_CODE_OK, description = "Account activated.")
    @ApiResponse(responseCode = "400", description = """
            `type`: `invalid-link` (or `validation` if the token has an invalid format).
            The same error is returned for an expired, already used, or nonexistent link.""")
    @PostMapping("/activate")
    public void activate(@Valid @RequestBody ActivateAccountRequest r) {
        registration.activate(r.token());
    }

    /**
     * Resends the activation link to the user's registered email address.
     * Subclasses may override this method to customize resend behavior.
     *
     * @param r request containing the destination email address
     * @return map containing confirmation message
     */
    @Operation(summary = "Resends the activation link",
               description = """
                        **Returns the SAME response whether or not the account exists**
                        (non-negotiable 5). Different responses would become an oracle for finding
                        registered addresses.

                        It sends email without authentication, so the gateway applies a stricter
                        per-IP limit than it does to the rest of `/auth`.""")
    @ApiResponse(responseCode = RESPONSE_CODE_OK,
            description = "Constant response. Does not reveal whether the email exists.")
    @PostMapping("/resend-activation")
    public Map<String, String> resendActivation(@Valid @RequestBody ResendCodeRequest r) {
        return Map.of("message", registration.resendActivation(r.email()));
    }
}
