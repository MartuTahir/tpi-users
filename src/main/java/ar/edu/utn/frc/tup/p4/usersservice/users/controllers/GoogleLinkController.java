package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GoogleLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signed-in Google link: ask for it, confirm it with the institutional code, remove it.
 */
@SuppressWarnings("PMD.CommentSize")
@Tag(name = "Google link")
@RestController
@RequestMapping("${app.api.private-path}/me/google-link")
public class GoogleLinkController {

    /** Google link flow. */
    private final GoogleLinkService googleLink;

    /**
     * @param googleLinkService the Google link flow
     */
    public GoogleLinkController(GoogleLinkService googleLinkService) {
        this.googleLink = googleLinkService;
    }

    /**
     * Asks to link a Google account. Nothing is saved until the code is confirmed.
     *
     * @param principal the signed-in account
     * @param body the Google ID token and whether replacing the backup address is accepted
     * @return {@code code_required}
     */
    @Operation(summary = "Asks to link a Google account",
            description = """
                    The Google token is verified first. Then, in order: the account can sign in, it has no
                    Google linked, that Google account is not on another account, and the Google address is
                    not another account's backup address. Any domain is accepted. If a different backup address
                    is stored and `accept_replacement` is not true, the answer is `replacement-required`.
                    The first failure stops the request: no code is sent and nothing is stored.
                    Otherwise a six-digit code is sent to the institutional mailbox only.""")
    @ApiResponse(responseCode = "200", description = "`result`: `code_required`. The code went to the institutional mailbox.")
    @ApiResponse(responseCode = "400", description = "`type`: `invalid-google-credential` or `institutional-email` (no address).")
    @ApiResponse(responseCode = "403", description = "`type`: `pending-account`.")
    @ApiResponse(responseCode = "409", description = """
            `type`: `replacement-required`, `google-already-linked`, `google-subject-taken`
            or `secondary-email-taken`.""")
    @ApiResponse(responseCode = "429", description = "`type`: `too-many-attempts`.")
    @ApiResponse(responseCode = "503", description = "`type`: `google-unavailable`. No client id is configured.")
    @PostMapping
    public GoogleLinkResponse request(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @Valid @RequestBody GoogleLinkRequest body) {
        return googleLink.request(principal.id(), body.credential(), body.replacementAccepted());
    }

    /**
     * Confirms the institutional code and links the Google account.
     *
     * @param principal the signed-in account
     * @param body the six-digit code
     */
    @Operation(summary = "Confirms the code and links the Google account",
            description = """
                    A correct code saves the Google account, leaves its address as the verified backup
                    address, releases any other backup address and publishes `GOOGLE_ACCOUNT_LINKED`.
                    No proof link is sent to that address: Google already proved the mailbox.
                    A wrong, expired or exhausted code answers `invalid-code` and saves nothing.""")
    @ApiResponse(responseCode = "204", description = "The Google account is linked.")
    @ApiResponse(responseCode = "400", description = "`type`: `invalid-code` or `institutional-email` (no address).")
    @ApiResponse(responseCode = "409", description = """
            `type`: `google-subject-taken` or `secondary-email-taken` when another account took it
            since the request, `google-already-linked`, or `replacement-required`.
            The code can be used again.""")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/confirm")
    public void confirm(@AuthenticationPrincipal GatewayPrincipal principal,
                        @Valid @RequestBody GoogleLinkConfirmRequest body) {
        googleLink.confirm(principal.id(), body.code());
    }

    /**
     * Unlinks the Google account. The backup address stays.
     *
     * @param principal the signed-in account
     */
    @Operation(summary = "Unlinks the Google account",
            description = """
                    Removes only the way to sign in with Google and publishes `GOOGLE_ACCOUNT_UNLINKED`.
                    The backup address and its verification stay as they were.""")
    @ApiResponse(responseCode = "204", description = "The Google account was unlinked.")
    @ApiResponse(responseCode = "404", description = "`type`: `google-not-linked`. No Google account was linked.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping
    public void unlink(@AuthenticationPrincipal GatewayPrincipal principal) {
        googleLink.unlink(principal.id());
    }
}
