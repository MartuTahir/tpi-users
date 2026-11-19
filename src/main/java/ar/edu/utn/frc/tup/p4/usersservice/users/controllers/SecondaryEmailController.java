package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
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
 * Signed-in backup email: request, confirm, resend and remove.
 */
@Tag(name = "Secondary email")
@RestController
@RequestMapping("${app.api.private-path}/me/secondary-email")
public class SecondaryEmailController {

    /** Backup-email flow. */
    private final SecondaryEmailService secondaryEmail;

    /**
     * @param secondaryEmailService the backup-email flow
     */
    public SecondaryEmailController(SecondaryEmailService secondaryEmailService) {
        this.secondaryEmail = secondaryEmailService;
    }

    /**
     * Asks to store a backup address. Nothing is mailed when the address is rejected.
     *
     * @param principal the signed-in account
     * @param body the requested address
     * @return {@code unchanged}, {@code verification_resent} or {@code code_required}
     */
    @Operation(summary = "Asks to store a backup email",
            description = """
                    Any domain is accepted. The account's own address (ignoring case) answers `same-as-main-email`.
                    An address already stored by another active account answers `secondary-email-taken`.
                    Both are rejected before any mail is sent.

                    While a Google account is linked, an address other than Google's unlinks it.
                    Without `accept_google_unlink: true` that answers `google-unlink-required` and
                    sends nothing. The flag is ignored for Google's own address.""")
    @ApiResponse(responseCode = "200", description = "`result`: `unchanged`, `verification_resent` or `code_required`.")
    @ApiResponse(responseCode = "400", description = "`type`: `same-as-main-email` or `institutional-email` (blank address).")
    @ApiResponse(responseCode = "409",
            description = "`type`: `secondary-email-taken` or `google-unlink-required`.")
    @ApiResponse(responseCode = "429", description = "`type`: `too-many-attempts`.")
    @PostMapping
    public SecondaryEmailRequestResponse request(@AuthenticationPrincipal GatewayPrincipal principal,
                                                 @Valid @RequestBody SecondaryEmailRequest body) {
        return secondaryEmail.request(principal.id(), body.email(), body.unlinkAccepted());
    }

    /**
     * Confirms the institutional code and stores the address unverified.
     *
     * @param principal the signed-in account
     * @param body the address and the code
     */
    @Operation(summary = "Confirms the code and stores the backup email unverified",
            description = """
                    `pending-mismatch` does not consume the code. `invalid-code` writes nothing.
                    A unique collision answers `secondary-email-taken` and the code can be used again.

                    If the request said that Google is unlinked, a correct code unlinks it and the new
                    address is stored unverified. Google's own address is stored verified instead, with
                    no proof link, because Google already proved that mailbox.""")
    @ApiResponse(responseCode = "204", description = "The address is stored and the proof link was sent.")
    @ApiResponse(responseCode = "400", description = "`type`: `pending-mismatch` or `invalid-code`.")
    @ApiResponse(responseCode = "409",
            description = "`type`: `secondary-email-taken` or `google-unlink-required`.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/confirm")
    public void confirm(@AuthenticationPrincipal GatewayPrincipal principal,
                        @Valid @RequestBody SecondaryEmailConfirmRequest body) {
        secondaryEmail.confirm(principal.id(), body.email(), body.code());
    }

    /**
     * Sends a fresh proof link for an unverified backup address.
     *
     * @param principal the signed-in account
     */
    @Operation(summary = "Resends the backup-email proof link",
            description = """
                    `secondary-already-verified` when the address is already confirmed.
                    `secondary-not-found` when none is stored. The previous link stops working.""")
    @ApiResponse(responseCode = "204", description = "A new proof link was sent.")
    @ApiResponse(responseCode = "404", description = "`type`: `secondary-not-found`.")
    @ApiResponse(responseCode = "409", description = "`type`: `secondary-already-verified`.")
    @ApiResponse(responseCode = "429", description = "`type`: `too-many-attempts`.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/resend")
    public void resend(@AuthenticationPrincipal GatewayPrincipal principal) {
        secondaryEmail.resend(principal.id());
    }

    /**
     * Removes the backup address. Does not send mail.
     *
     * @param principal the signed-in account
     */
    @Operation(summary = "Removes the backup email",
            description = "Clears the address and invalidates the code, the intent and the proof link. No mail is sent.")
    @ApiResponse(responseCode = "204", description = "The backup address was removed.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping
    public void remove(@AuthenticationPrincipal GatewayPrincipal principal) {
        secondaryEmail.remove(principal.id());
    }
}
