package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailLinkRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public proof of a backup mailbox. A GET does not spend the token.
 */
@Tag(name = "Secondary email (public)")
@RestController
@RequestMapping("${app.api.public-path}/registration/secondary-email")
public class SecondaryEmailLinkController {

    /** Backup-email flow. */
    private final SecondaryEmailService secondaryEmail;

    /**
     * @param secondaryEmailService the backup-email flow
     */
    public SecondaryEmailLinkController(SecondaryEmailService secondaryEmailService) {
        this.secondaryEmail = secondaryEmailService;
    }

    /**
     * Checks a proof link without spending it.
     *
     * @param token the token from the link
     */
    @Operation(summary = "Checks a backup-email proof link without spending it",
            description = "An expired, used or unknown token answers `invalid-link` and does not mark the address verified.")
    @ApiResponse(responseCode = "204", description = "The token is still valid.")
    @ApiResponse(responseCode = "400", description = "`type`: `invalid-link`.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @GetMapping("/confirm")
    public void preview(@RequestParam("token") String token) {
        secondaryEmail.previewLink(token);
    }

    /**
     * Marks the backup address verified.
     *
     * @param body the token from the link
     */
    @Operation(summary = "Confirms the backup-email proof link",
            description = """
                    An expired, used or unknown token answers `invalid-link` and does not mark the address.
                    A unique collision answers `secondary-email-taken` and the token can be used again.""")
    @ApiResponse(responseCode = "204", description = "The backup address is verified.")
    @ApiResponse(responseCode = "400", description = "`type`: `invalid-link`.")
    @ApiResponse(responseCode = "409", description = "`type`: `secondary-email-taken`.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/confirm")
    public void confirm(@Valid @RequestBody SecondaryEmailLinkRequest body) {
        secondaryEmail.confirmLink(body.token());
    }
}
