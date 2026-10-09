package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * Where the student stands after register, verify-otp or resend-otp.
 *
 * @param status OTP_SENT or READY_FOR_CODE
 */
public record InvitationRegisterResponse(String status) {
}
