package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.NotesAuthorRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Own lifecycle and independently authorized, bounded Notes reads. */
@Service
public class NotesService {
    /** Maximum untrusted peer candidates, before deduplication. */
    public static final int MAX_PEERS = 20;
    /** Maximum time spent starting academic checks in one request. */
    private static final Duration MEMBERSHIP_BUDGET = Duration.ofSeconds(3);
    /** Exactly one day per publication. */
    private static final Duration LIFETIME = Duration.ofHours(24);
    /** Local account authority. */
    private final UserRepository users;
    /** Administrator-only bounded account discovery. */
    private final NotesAuthorRepository authors;
    /** Ephemeral persistence. */
    private final NoteStore store;
    /** Academic authority. */
    private final NoteMembershipClient memberships;
    /** Application UTC clock. */
    private final Clock clock;

    /** @param accounts local account authority
     * @param directory bounded administrator discovery
     * @param notes ephemeral persistence
     * @param academic academic authority
     * @param timeSource application UTC clock
     */
    public NotesService(UserRepository accounts, NotesAuthorRepository directory, NoteStore notes,
                        NoteMembershipClient academic, Clock timeSource) {
        this.users = accounts;
        this.authors = directory;
        this.store = notes;
        this.memberships = academic;
        this.clock = timeSource;
    }

    /** @param author trusted principal id
     * @param text untrusted plain text
     * @return the confirmed replacement
     */
    public Note publish(UUID author, String text) {
        requireActive(author);
        store.throttle(author, true);
        String validated = NoteText.validate(text);
        Instant now = clock.instant();
        Note note = new Note(UUID.randomUUID(), author, validated, now, now.plus(LIFETIME));
        store.save(note);
        return note;
    }

    /** @param author trusted principal id
     * @param noteId stale identifiers never delete a newer note
     */
    public void delete(UUID author, UUID noteId) {
        requireActive(author);
        store.throttle(author, true);
        store.delete(author, noteId);
    }

    /** @param author trusted principal id
     * @param cohort one candidate cohort, absent for own-only reads
     * @param peers at most twenty untrusted candidates
     * @return own note first and only independently authorized peer notes
     */
    public Feed feed(UUID author, UUID cohort, List<UUID> peers) {
        return feed(author, cohort, peers, null, null);
    }

    /** @param author trusted person id, whose current database role is authoritative
     * @param cohort academic cohort, absent for administrators
     * @param peers bounded academic candidates
     * @param authorRole administrator-only role filter, or ALL
     * @param after administrator-only exclusive account cursor
     * @return one bounded, independently authorized discovery window
     */
    public Feed feed(UUID author, UUID cohort, List<UUID> peers, String authorRole, UUID after) {
        User requester = requireActive(author);
        if (peers == null || peers.size() > MAX_PEERS || peers.stream().anyMatch(java.util.Objects::isNull)
                || cohort == null && !peers.isEmpty()) {
            throw ApiException.validation("Supply one cohort and at most 20 peer UUIDs, or neither.");
        }
        if (requester.getRole() == Role.ADMIN) {
            if (cohort != null || !peers.isEmpty()) {
                throw ApiException.validation("Administrator Notes discovery does not accept cohort candidates.");
            }
            return administratorFeed(requester, authorRole, after);
        }
        if (authorRole != null || after != null) {
            throw ApiException.accessDenied();
        }
        store.throttle(author, false);
        List<UUID> authorized = new ArrayList<>();
        authorized.add(author);
        boolean partial = authorize(requester, cohort, peers, authorized);
        return readFeed(author, authorized, partial, List.of(), null);
    }

    private Feed administratorFeed(User requester, String authorRole, UUID after) {
        Role role = null;
        if (authorRole != null && !"ALL".equals(authorRole)) {
            role = Arrays.stream(Role.values()).filter(candidate -> candidate.name().equals(authorRole))
                    .findFirst().orElseThrow(() -> ApiException.validation("Unknown Notes author role."));
        }
        UUID author = requester.getId();
        store.throttle(author, false);
        List<User> candidates = authors.findCandidates(author, role, after, Limit.of(MAX_PEERS + 1));
        List<User> window = candidates.stream().limit(MAX_PEERS).toList();
        List<UUID> authorized = new ArrayList<>();
        authorized.add(author);
        window.forEach(account -> authorized.add(account.getId()));
        UUID next = candidates.size() > MAX_PEERS ? window.getLast().getId() : null;
        return readFeed(author, authorized, false, window, next);
    }

    private Feed readFeed(UUID author, List<UUID> authorized, boolean partial, List<User> accounts, UUID next) {
        List<Note> stored = store.read(authorized);
        Instant now = clock.instant();
        List<Note> notes = stored.stream()
                .filter(note -> authorized.contains(note.authorId()) && note.expiresAt().isAfter(now))
                .sorted(Comparator.comparing((Note note) -> !author.equals(note.authorId()))
                        .thenComparing(Note::createdAt, Comparator.reverseOrder()).thenComparing(Note::id))
                .toList();
        List<Author> identities = accounts.stream()
                .filter(account -> notes.stream().anyMatch(note -> note.authorId().equals(account.getId())))
                .map(account -> new Author(account.getId(), account.getFirstNames() + " " + account.getLastNames(),
                        account.getRole())).toList();
        return new Feed(notes, partial, now, identities, next);
    }

    private boolean authorize(User requester, UUID cohort, List<UUID> peers, List<UUID> authorized) {
        if (cohort == null || peers.isEmpty() || !academicRole(requester)) {
            return false;
        }
        long deadline = System.nanoTime() + MEMBERSHIP_BUDGET.toNanos();
        NoteMembershipClient.Access own = memberships.check(requester.getOrganizationId(), cohort, requester.getId());
        if (own != NoteMembershipClient.Access.ALLOWED) {
            return own == NoteMembershipClient.Access.UNAVAILABLE;
        }
        List<UUID> candidates = peers.stream().filter(id -> !id.equals(requester.getId())).distinct().toList();
        if (candidates.isEmpty()) {
            return false;
        }
        List<User> accounts = users.findByIdInAndDeletedAtIsNull(candidates);
        boolean partial = false;
        for (User account : accounts) {
            if (System.nanoTime() >= deadline) {
                return true;
            }
            if (account.getAccountStatus() == AccountStatus.ACTIVE && academicRole(account)) {
                NoteMembershipClient.Access access = memberships.check(account.getOrganizationId(), cohort, account.getId());
                if (access == NoteMembershipClient.Access.ALLOWED) {
                    authorized.add(account.getId());
                }
                partial |= access == NoteMembershipClient.Access.UNAVAILABLE;
            }
        }
        return partial;
    }

    private User requireActive(UUID author) {
        return users.findByIdAndDeletedAtIsNull(author)
                .filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(ApiException::accessDenied);
    }

    private boolean academicRole(User account) {
        return account.getRole() == Role.STUDENT || account.getRole() == Role.PROFESSOR;
    }

    /** Bounded feed; administrator cursors advance over inspected accounts.
     * @param notes authorized live notes
     * @param visibilityPartial an authority check failed or the deadline was reached
     * @param serverTime response-time clock anchor
     * @param authors minimal identities for authorized live administrator results
     * @param nextCursor exclusive administrator cursor, absent at exhaustion
     */
    public record Feed(List<Note> notes, @JsonProperty("visibility_partial") boolean visibilityPartial,
                       @JsonProperty("server_time") Instant serverTime, List<Author> authors,
                       @JsonProperty("next_cursor") UUID nextCursor) { }

    /** @param userId authorized note author
     * @param name display name, without profile or contact data
     * @param role current account role
     */
    public record Author(@JsonProperty("user_id") UUID userId, String name, Role role) { }
}
