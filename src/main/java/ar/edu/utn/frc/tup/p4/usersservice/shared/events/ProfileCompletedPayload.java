package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * Payload of {@code PROFILE_COMPLETED}: the account finished onboarding.
 *
 * @param userId      the account whose onboarding closed
 * @param completedAt when it closed, ISO-8601
 */
public record ProfileCompletedPayload(String userId, String completedAt) {
}
