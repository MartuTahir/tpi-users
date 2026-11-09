package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;

/**
 * Body of the mascot setting change. {@code Boolean} and not
 * {@code boolean}: a missing field must be rejected, not read as "off".
 *
 * @param mascot the mascot to show; {@code NONE} turns it off
 * @param onSignIn whether it shows on sign-in and registration
 * @param forStudents whether students see it once signed in
 * @param forStaff whether professors and admins see it once signed in
 */
// The @param documentation keeps the API contract explicit.
@SuppressWarnings("PMD.CommentSize")
public record MascotSetting(
        @NotNull @JsonProperty("mascot") Mascot mascot,
        @NotNull @JsonProperty("on_sign_in") Boolean onSignIn,
        @NotNull @JsonProperty("for_students") Boolean forStudents,
        @NotNull @JsonProperty("for_staff") Boolean forStaff) { }
