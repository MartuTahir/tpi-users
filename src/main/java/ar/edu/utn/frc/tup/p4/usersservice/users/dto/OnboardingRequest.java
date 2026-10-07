package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;

/**
 * DEC-GL-11: onboarding body is only the tour confirmation.
 *
 * @param tourOk the tour confirmation flag.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OnboardingRequest(@AssertTrue @JsonProperty("tour_ok") boolean tourOk) { }
