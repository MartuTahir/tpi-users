package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * State of one magic link, serialized into Redis under
 * {@code invit:token:{sha256}}; the plaintext token never reaches the store
 * nor a log line. It carries everything the flow needs to recover: the
 * classification at issue time (using the link re-classifies), the roster
 * entry, the cohort, the normalized e-mail, the course name shown by
 * {@code peek}, the real expiry reported to Cursos in E2, the delivery result
 * of the mail that carries it and the id of that mail.
 *
 * <p>The stored format stays version 1: the delivery fields are additive and a
 * pod still running the previous release ignores them, so a rolling deploy
 * never turns a live link into a corrupt one. Version 2 is still READ because
 * a pre-release build wrote it, but this service never writes it.
 *
 * @param version format version of the stored JSON, serialized as {@code v}
 * @param kind classification at issue time
 * @param rosterEntryId roster entry the link belongs to
 * @param courseCohortId cohort the invitation belongs to
 * @param email normalized e-mail the link was sent to
 * @param courseName name shown to the student
 * @param expiresAt real expiry of the link
 * @param deliveryStatus delivery state of the mail, never null
 * @param deliveryUpdatedAt moment of the last applied result, null while queued
 * @param deliveryReason provider reason of the last applied result, nullable
 * @param mailEventId {@code event_id} of the E4 mail carrying this link, nullable
 * @param organizationId trusted organization of origin for this invitation
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
public record InvitationTokenState(
        @JsonProperty("v") int version,
        InvitationKind kind,
        UUID rosterEntryId,
        UUID courseCohortId,
        String email,
        String courseName,
        Instant expiresAt,
        InvitationDeliveryStatus deliveryStatus,
        Instant deliveryUpdatedAt,
        String deliveryReason,
        UUID mailEventId,
        @JsonProperty("organization_id") UUID organizationId) {

    /**
     * Version this service writes today. Adding fields does not bump it: the
     * previous release must keep reading a state written by this one.
     */
    public static final int CURRENT_VERSION = 1;

    /** Oldest version this service still reads. */
    private static final int OLDEST_SUPPORTED_VERSION = 1;

    /** Newest version this service still reads, for values of a pre-release build. */
    private static final int MAX_READABLE_VERSION = 2;

    /** Validates every component so a malformed stored value cannot leak in. */
    public InvitationTokenState {
        if (version < OLDEST_SUPPORTED_VERSION || version > MAX_READABLE_VERSION) {
            throw new IllegalArgumentException("Unsupported invitation token version: " + version);
        }
        Objects.requireNonNull(kind, "kind is required");
        Objects.requireNonNull(rosterEntryId, "rosterEntryId is required");
        Objects.requireNonNull(courseCohortId, "courseCohortId is required");
        Objects.requireNonNull(email, "email is required");
        Objects.requireNonNull(courseName, "courseName is required");
        Objects.requireNonNull(expiresAt, "expiresAt is required");
        Objects.requireNonNull(organizationId, "organizationId is required");
        if (deliveryStatus == null) {
            // A state written before E5 was consumed has no delivery fields:
            // its mail is queued by definition.
            deliveryStatus = InvitationDeliveryStatus.QUEUED;
        }
    }

    /**
     * Builds a state with the delivery fields at their initial values. Kept for
     * callers that issue a link before its mail is queued.
     *
     * @param formatVersion format version of the stored JSON
     * @param classification classification at issue time
     * @param entryId roster entry the link belongs to
     * @param cohortId cohort the invitation belongs to
     * @param address normalized e-mail the link was sent to
     * @param name name shown to the student
     * @param expiry real expiry of the link
     * @param organization trusted organization of origin for this invitation
     */
    public InvitationTokenState(int formatVersion, InvitationKind classification, UUID entryId,
                                UUID cohortId, String address, String name, Instant expiry,
                                UUID organization) {
        this(formatVersion, classification, entryId, cohortId, address, name, expiry,
                InvitationDeliveryStatus.QUEUED, null, null, null, organization);
    }

    /**
     * @param now moment to compare against
     * @return whether the link can no longer be redeemed
     */
    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }

    /**
     * Returns a copy with the next delivery state. The stored version is kept
     * as it is, so this write stays readable by the previous release.
     *
     * @param status new delivery status
     * @param occurredAt moment of the applied result
     * @param reason provider reason, nullable
     * @return the updated state
     */
    public InvitationTokenState withDelivery(InvitationDeliveryStatus status, Instant occurredAt, String reason) {
        return new InvitationTokenState(version, kind, rosterEntryId, courseCohortId, email,
                courseName, expiresAt, status, occurredAt, reason, mailEventId, organizationId);
    }

    /**
     * Returns a copy that remembers which mail request carries this link, so
     * deleting the link can also delete its delivery-result index.
     *
     * @param eventId {@code event_id} of the E4 mail request
     * @return the updated state
     */
    public InvitationTokenState withMail(UUID eventId) {
        return new InvitationTokenState(version, kind, rosterEntryId, courseCohortId, email,
                courseName, expiresAt, deliveryStatus, deliveryUpdatedAt, deliveryReason, eventId,
                organizationId);
    }
}
