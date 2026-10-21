package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationPeekResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationRegisterResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationResendOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationTokenRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationVerifyOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationFlowService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public course-invitation endpoints that prepare the account. The redeem,
 * which emits the session, lives in {@code auth/}; all of them hang off the
 * public prefix so the gateway forwards them without a token and the account
 * gate never sees them.
 */
@Tag(name = "Invitations (public)",
     description = "Peek an invitation link and prepare the invited account.")
@RestController
@RequestMapping("${app.api.public-path}/invitations")
public class InvitationController {

    /** HTTP 200 status code used in @ApiResponse annotations. */
    private static final String HTTP_OK = "200";

    /** HTTP 404 status code used in @ApiResponse annotations. */
    private static final String HTTP_NOT_FOUND = "404";

    /** HTTP 429 status code used in @ApiResponse annotations. */
    private static final String HTTP_TOO_MANY_REQUESTS = "429";

    /** Repeated description of the generic unusable-link response. */
    private static final String INVALID_INVITATION_DESC = "`type`: `invalid-invitation`.";

    /** Standard rate-limit response for public invitation endpoints. */
    private static final String TOO_MANY_ATTEMPTS_DESC = "`type`: `too-many-attempts` (per token).";

    /** Peek, register, avatar and OTP orchestration. */
    private final InvitationFlowService flow;
    /** Resolves active organizations selected by invitation requests. */
    private final OrganizationEntryService organizations;

    /** Creates the public invitation controller.
     *
     * @param invitationFlowService invitation orchestration
     * @param organizationEntryService resolver for public organization slugs
     */
    public InvitationController(InvitationFlowService invitationFlowService,
                                OrganizationEntryService organizationEntryService) {
        this.flow = invitationFlowService;
        this.organizations = organizationEntryService;
    }

    /**
    /**
     * Reads the invitation without consuming it.
     *
     * @param req the token read from the URL fragment
     * @return kind, e-mail, course name, cohort id and the next screen
     */
    @Operation(summary = "Reads an invitation link without consuming it",
               description = """
                       Safe against mail scanners: opening the page does not burn the link.
                       The account is re-classified, so `kind` and `next_step` always describe
                       the present. An unknown, expired, consumed, locked or revoked link
                       answers the same 404 `invalid-invitation`.""")
    @ApiResponse(responseCode = HTTP_OK,
            description = "`kind`, `email`, `course_name`, `course_cohort_id` and `next_step`.")
    @ApiResponse(responseCode = HTTP_NOT_FOUND, description = INVALID_INVITATION_DESC)
    @PostMapping("/peek")
    public InvitationPeekResponse peek(@Valid @RequestBody InvitationTokenRequest req) {
        return flow.peek(req.token(), organizations.requireActive(req.organizationSlug()).getId());
    }

    /**
 * Registers an invited student, or resumes one that stopped before
 * verifying the e-mail.
 *
 * @param req the registration form bound to the token
 * @return OTP_SENT, or READY_FOR_CODE when the account needed no write
 */
    @Operation(summary = "Registers an invited student",
               description = """
                       The e-mail comes from the token, never from the body, so nobody can
                       register an address the link was not sent to. `ACTIVE` and
                       `PENDING_COURSE` accounts answer `READY_FOR_CODE` without writing.
                       A `409 duplicate-legajo` means the legajo already exists.""")
    @ApiResponse(responseCode = HTTP_OK, description = "`status`: `OTP_SENT` or `READY_FOR_CODE`.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation` (form, password or terms).")
    @ApiResponse(responseCode = "403", description = "`type`: `email-not-whitelisted` (foreign domain).")
    @ApiResponse(responseCode = HTTP_NOT_FOUND, description = INVALID_INVITATION_DESC)
    @ApiResponse(responseCode = "409", description = "`type`: `duplicate-legajo`.")
    @ApiResponse(responseCode = HTTP_TOO_MANY_REQUESTS, description = TOO_MANY_ATTEMPTS_DESC)
    @PostMapping("/register")
    public InvitationRegisterResponse register(@Valid @RequestBody InvitationRegisterRequest req) {
        return flow.register(req, organizations.requireActive(req.organizationSlug()).getId());
    }

    /**
 * Verifies the 6-digit code of an invited registration.
 *
 * @param req the token and the code
 * @return READY_FOR_CODE
 */
    @Operation(summary = "Verifies the 6-digit code",
               description = """
                       Moves the account to `PENDING_COURSE` and reports `REGISTERED` to
                       Cursos. The invitation token is NOT consumed: it is still needed to
                       redeem the link. The same `invalid-code` is returned for a wrong, an
                       expired and a code from before a resend.""")
    @ApiResponse(responseCode = HTTP_OK, description = "`status`: `READY_FOR_CODE`.")
    @ApiResponse(responseCode = "400", description = "`type`: `invalid-code` or `validation`.")
    @ApiResponse(responseCode = HTTP_NOT_FOUND, description = INVALID_INVITATION_DESC)
    @ApiResponse(responseCode = HTTP_TOO_MANY_REQUESTS, description = TOO_MANY_ATTEMPTS_DESC)
    @PostMapping("/verify-otp")
    public InvitationRegisterResponse verifyOtp(@Valid @RequestBody InvitationVerifyOtpRequest req) {
        return flow.verifyOtp(req, organizations.requireActive(req.organizationSlug()).getId());
    }

    /**
 * Sends a new 6-digit code for a pending registration.
 *
 * @param req the token of a pending registration
 * @return OTP_SENT
 */
    @Operation(summary = "Resends the 6-digit code",
               description = """
                       Budgeted per token: changing IP does not reset it. Regenerating a
                       code does not reset its wrong-attempt budget, so guessing cannot be
                       extended by asking for a new one.""")
    @ApiResponse(responseCode = HTTP_OK, description = "`status`: `OTP_SENT`.")
    @ApiResponse(responseCode = HTTP_NOT_FOUND, description = INVALID_INVITATION_DESC)
    @ApiResponse(responseCode = HTTP_TOO_MANY_REQUESTS, description = TOO_MANY_ATTEMPTS_DESC)
    @PostMapping("/resend-otp")
    public InvitationRegisterResponse resendOtp(@Valid @RequestBody InvitationResendOtpRequest req) {
        return flow.resendOtp(req, organizations.requireActive(req.organizationSlug()).getId());
    }

    /**
 * Issues a presigned URL for the photo of an invited student.
 *
 * @param req the token, content type and size
 * @return the URL to PUT to, its key and expiry
 */
    @Operation(summary = "Presigned URL for the invitation photo",
               description = """
                       PUT the raw bytes within 1 minute with the same `Content-Type`.
                       The key lives under `pending/invitation/{hash}/` and only the SAME
                       token can promote it during registration. Allowed: image/jpeg,
                       image/png, image/webp, up to 5 MB.""")
    @ApiResponse(responseCode = HTTP_OK, description = "The upload URL, the object key and its expiry.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation` or `invalid-avatar`.")
    @ApiResponse(responseCode = HTTP_NOT_FOUND, description = INVALID_INVITATION_DESC)
    @ApiResponse(responseCode = HTTP_TOO_MANY_REQUESTS, description = TOO_MANY_ATTEMPTS_DESC)
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`.")
    @PostMapping("/avatar-upload")
    public InvitationAvatarUploadResponse avatarUpload(@Valid @RequestBody InvitationAvatarUploadRequest req) {
        return flow.avatarUpload(req, organizations.requireActive(req.organizationSlug()).getId());
    }
}
