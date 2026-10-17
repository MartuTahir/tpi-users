package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * What the attendance service asks about a student who is confirming a QR class.
 *
 * @param studentId the student who confirms
 * @param deviceId the {@code fu_did} cookie of the request, or {@code null} when the browser sent none
 * @param sessionId the student's session, from {@code X-Session-Id}
 * @param otherStudentIdsInClass students who already confirmed in the same class
 * @param cohortStudentIds students of the class cohort, or {@code null} when the caller does not send them
 */
@SuppressWarnings("PMD.CommentSize")
public record DeviceSignalsRequest(
        @NotNull @JsonProperty("student_id") UUID studentId,
        @Pattern(regexp = DeviceSignalsRequest.DEVICE_ID_REGEX)
        @Size(max = DeviceSignalsRequest.MAX_ID_LENGTH) @JsonProperty("device_id") String deviceId,
        @NotBlank @Size(max = DeviceSignalsRequest.MAX_ID_LENGTH) @JsonProperty("session_id") String sessionId,
        @NotNull @Size(max = DeviceSignalsRequest.MAX_OTHERS)
        @JsonProperty("other_student_ids_in_class") List<@NotNull UUID> otherStudentIdsInClass,
        @Size(max = DeviceSignalsRequest.MAX_COHORT) @JsonProperty("cohort_student_ids")
        List<@NotNull UUID> cohortStudentIds) {

    /** A device id is a UUID, the only value the {@code fu_did} cookie can legitimately hold. */
    public static final String DEVICE_ID_REGEX =
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";

    /** Longest device or session id the caller may send. */
    public static final int MAX_ID_LENGTH = 64;

    /** Most students of a class the caller may list. */
    public static final int MAX_OTHERS = 1000;

    /** Most students of a cohort the caller may list. */
    public static final int MAX_COHORT = 5000;
}
