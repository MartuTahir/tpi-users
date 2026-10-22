package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAuditEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAuditEvent.Subject;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditActorType;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAuditEventRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.UUID;

/**
 * Writes the terms audit log. Call it in the transaction of the thing it records, so the row exists
 * together with what it says happened, or not at all.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class TermsAuditRecorder {

    /** Where the rows go. */
    private final TermsAuditEventRepository events;

    /** Stamps "when". */
    private final Clock clock;

    /**
     * @param eventRepository where the rows go
     * @param systemClock stamps "when"
     */
    public TermsAuditRecorder(TermsAuditEventRepository eventRepository, Clock systemClock) {
        this.events = eventRepository;
        this.clock = systemClock;
    }

    /**
     * @param version a version
     * @return the version as an audit row names it
     */
    public static Subject subject(TermsVersion version) {
        return new Subject(version.getId(), version.getVersionCode());
    }

    /**
     * Something an admin did with a version. The admin is the caller of the request in progress; with
     * none (a job), the row is the platform's.
     *
     * @param action what was done
     * @param subject the version it was done to
     * @param details what the action carried, or {@code null}
     */
    public void byAdmin(TermsAuditAction action, Subject subject, String details) {
        UUID admin = currentPerson();
        if (admin == null) {
            bySystem(action, subject, details);
            return;
        }
        events.save(TermsAuditEvent.of(action, TermsAuditActorType.ADMIN, admin, null, subject, details,
                clock.instant()));
    }

    /**
     * Something the platform did with a version, with nobody asking.
     *
     * @param action what was done
     * @param subject the version it was done to
     * @param details what the action carried, or {@code null}
     */
    public void bySystem(TermsAuditAction action, Subject subject, String details) {
        events.save(TermsAuditEvent.of(action, TermsAuditActorType.SYSTEM, null, null, subject, details,
                clock.instant()));
    }

    /**
     * Something a person did with their own acceptance.
     *
     * @param action what was done
     * @param userId the person
     * @param versionCode the version it concerns, or {@code null}
     * @param details what the action carried, or {@code null}
     */
    public void byUser(TermsAuditAction action, UUID userId, String versionCode, String details) {
        events.save(TermsAuditEvent.of(action, TermsAuditActorType.USER, userId, userId,
                new Subject(null, versionCode), details, clock.instant()));
    }

    /**
     * Something that happened to a person's acceptance without them doing it, such as an early
     * acceptance voided by a cancelled launch.
     *
     * @param action what happened
     * @param userId the person it happened to
     * @param versionCode the version it concerns
     * @param details what the action carried, or {@code null}
     */
    public void recordForUser(TermsAuditAction action, UUID userId, String versionCode, String details) {
        events.save(TermsAuditEvent.of(action, TermsAuditActorType.SYSTEM, null, userId,
                new Subject(null, versionCode), details, clock.instant()));
    }

    private static UUID currentPerson() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof GatewayPrincipal principal && principal.isPerson()) {
            return principal.id();
        }
        return null;
    }
}
