package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationPeekResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationTokenRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationFlowService;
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

    /** Peek, register, avatar and OTP orchestration. */
    private final InvitationFlowService flow;

    /**
     * @param invitationFlowService invitation orchestration
     */
    public InvitationController(InvitationFlowService invitationFlowService) {
        this.flow = invitationFlowService;
    }

    /**
     * Reads the invitation without consuming it.
     *
     * @param req the token read from the URL fragment
     * @return kind, e-mail, course name and the next screen
     */
    @Operation(summary = "Reads an invitation link without consuming it",
               description = """
                       Safe against mail scanners: opening the page does not burn the link.
                       The account is re-classified, so `kind` and `next_step` always describe
                       the present. An unknown, expired, consumed, locked or revoked link
                       answers the same 404 `invalid-invitation`.""")
    @ApiResponse(responseCode = "200", description = "`kind`, `email`, `course_name` and `next_step`.")
    @ApiResponse(responseCode = "404", description = "`type`: `invalid-invitation`.")
    @PostMapping("/peek")
    public InvitationPeekResponse peek(@Valid @RequestBody InvitationTokenRequest req) {
        return flow.peek(req.token());
    }
}
