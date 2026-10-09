package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationPeekResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationResendOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationStepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationVerifyOtpRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationHandler;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("${app.api.public-path}/staff-invitations")
@Tag(name = "Staff invitations (public)", description = "Completes staff invitation registration and mailbox verification.")
public class StaffInvitationController {
    private final StaffInvitationHandler handler;

    public StaffInvitationController(StaffInvitationHandler handler) {
        this.handler = handler;
    }

    @PostMapping("/peek")
    @Operation(summary = "Reads a staff invitation without consuming it")
    @ApiResponse(responseCode = "200", description = "Invitation role, next step, and expiry.")
    @ApiResponse(responseCode = "404", description = "`type`: `invalid-invitation`.")
    public StaffInvitationPeekResponse peek(@Valid @RequestBody StaffInvitationResendOtpRequest request) {
        return handler.peek(request.token());
    }

    @PostMapping("/register")
    @Operation(summary = "Stages staff registration and sends a mailbox code")
    @ApiResponse(responseCode = "200", description = "`next_step`: `verify_email`.")
    @ApiResponse(responseCode = "404", description = "`type`: `invalid-invitation`.")
    public StaffInvitationStepResponse register(@Valid @RequestBody StaffInvitationRegisterRequest request) {
        return handler.register(request);
    }

    @PostMapping("/verify-otp")
    @Operation(summary = "Verifies the invitation mailbox code without opening a session")
    @ApiResponse(responseCode = "200", description = "`next_step`: `login`.")
    @ApiResponse(responseCode = "404", description = "`type`: `invalid-invitation`.")
    public StaffInvitationStepResponse verify(@Valid @RequestBody StaffInvitationVerifyOtpRequest request) {
        return handler.verifyOtp(request.token(), request.code());
    }

    @PostMapping("/resend-otp")
    @Operation(summary = "Resends the generic invitation mailbox challenge")
    @ApiResponse(responseCode = "202", description = "Accepted with an empty response body.")
    public ResponseEntity<Void> resend(@Valid @RequestBody StaffInvitationResendOtpRequest request) {
        handler.resendOtp(request.token());
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }
}
