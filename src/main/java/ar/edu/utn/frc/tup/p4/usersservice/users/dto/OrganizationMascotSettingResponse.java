package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Organization-specific mascot setting.
 *
 * @param organizationId organization the setting belongs to
 * @param mascot the mascot shown; {@code NONE} when off
 * @param onSignIn whether it shows on sign-in and registration
 * @param forStudents whether students see it once signed in
 * @param forStaff whether professors and admins see it once signed in
 */
// The @param documentation keeps the API contract explicit.
@SuppressWarnings("PMD.CommentSize")
public record OrganizationMascotSettingResponse(
        @JsonProperty("organization_id") UUID organizationId,
        @JsonProperty("mascot") Mascot mascot,
        @JsonProperty("on_sign_in") boolean onSignIn,
        @JsonProperty("for_students") boolean forStudents,
        @JsonProperty("for_staff") boolean forStaff) { }
