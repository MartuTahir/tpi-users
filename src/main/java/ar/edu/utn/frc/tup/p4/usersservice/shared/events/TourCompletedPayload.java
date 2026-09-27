package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * Payload of {@code TOUR_COMPLETED}.
 *
 * @param userId      the account that finished the guided tour
 * @param completedAt when it was recorded, ISO-8601
 */
public record TourCompletedPayload(String userId, String completedAt) {
}
