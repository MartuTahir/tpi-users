package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record StaffInvitationStepResponse(@JsonProperty("next_step") String nextStep) { }
