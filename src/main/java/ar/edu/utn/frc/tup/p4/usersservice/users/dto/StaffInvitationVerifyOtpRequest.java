package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;

public record StaffInvitationVerifyOtpRequest(@NotBlank String token, @NotBlank String code) { }
