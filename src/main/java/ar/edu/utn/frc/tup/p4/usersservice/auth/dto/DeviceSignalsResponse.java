package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What users-service knows about the device of a student, relative to the student's current
 * session. A pair created by the login of that same session does not count as known: the
 * question is whether the browser was known before this login.
 *
 * @param knownDevicesCount devices of the student that were known before the current session
 * @param deviceKnownForStudent whether the presented device was among them
 * @param deviceUsedByOtherStudentIds other users who logged in from the presented device
 * @param deviceSharedInClassWith students of the class list who logged in from the presented device
 * @param deviceUsedByCohortStudent whether any student of the cohort list logged in from the presented
 *                                  device; computed on all its users, so the lookup limit never hides one
 * @param sessionStartedAt when the current session began, or {@code null} when it is unknown
 */
@SuppressWarnings("PMD.CommentSize")
public record DeviceSignalsResponse(
        @JsonProperty("known_devices_count") int knownDevicesCount,
        @JsonProperty("device_known_for_student") boolean deviceKnownForStudent,
        @JsonProperty("device_used_by_other_student_ids") List<UUID> deviceUsedByOtherStudentIds,
        @JsonProperty("device_shared_in_class_with") List<UUID> deviceSharedInClassWith,
        @JsonProperty("device_used_by_cohort_student") boolean deviceUsedByCohortStudent,
        @JsonProperty("session_started_at") Instant sessionStartedAt) {
}
