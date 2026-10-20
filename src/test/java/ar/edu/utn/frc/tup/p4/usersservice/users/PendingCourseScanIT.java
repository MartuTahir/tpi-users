package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cursor query behind the PENDING_COURSE reconciler, against a real MySQL:
 * it must page without repeats or gaps, stay put when rows leave the set mid-scan,
 * accept the null cursor of the first call, and skip the accounts the reconciler
 * gave up on.
 *
 * <p>The database is shared with every other test class and never cleaned, so each
 * test starts its scan right after a sentinel row it created itself and only sees
 * the rows created afterwards.
 */
class PendingCourseScanIT extends AbstractIntegrationTest {

    /** Orders rows the way the query does: creation time, then id. */
    private static final Comparator<User> QUERY_ORDER =
            Comparator.comparing(User::getCreatedAt).thenComparing(user -> user.getId().toString());

    @Autowired UserRepository users;

    private User saved(String tag, Role role, AccountStatus status) {
        User user = User.create("Ana", "Perez", tag + "-" + UUID.randomUUID() + "@utn.edu.ar",
                "hash", role, "v1");
        user.forceStatusForTest(status);
        return stored(users.saveAndFlush(user));
    }

    /** Re-reads the row so the creation time is the one the database kept. */
    private User stored(User user) {
        return users.findById(user.getId()).orElseThrow();
    }

    private User pendingStudent(String tag) {
        return saved(tag, Role.STUDENT, AccountStatus.PENDING_COURSE);
    }

    private List<User> after(User cursor, int limit) {
        return users.findReconcilableByRoleAndStatusAfter(Role.STUDENT, AccountStatus.PENDING_COURSE,
                cursor == null ? null : cursor.getCreatedAt(), cursor == null ? null : cursor.getId(),
                Limit.of(limit));
    }

    private static List<UUID> ids(List<User> rows) {
        return rows.stream().map(User::getId).toList();
    }

    @Test
    void pagesThroughOnlyPendingStudentsWithoutRepeatsOrGaps() {
        User sentinel = saved("sentinel", Role.STUDENT, AccountStatus.ACTIVE);
        List<User> pending = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            pending.add(pendingStudent("p" + i));
        }
        saved("professor", Role.PROFESSOR, AccountStatus.PENDING_COURSE);
        saved("active", Role.STUDENT, AccountStatus.ACTIVE);

        List<User> seen = new ArrayList<>();
        User cursor = sentinel;
        for (List<User> page = after(cursor, 2); !page.isEmpty(); page = after(cursor, 2)) {
            assertThat(page).hasSizeLessThanOrEqualTo(2);
            seen.addAll(page);
            cursor = page.getLast();
        }

        assertThat(ids(seen)).containsExactlyElementsOf(ids(pending.stream().sorted(QUERY_ORDER).toList()));
    }

    @Test
    void rowsLeavingTheSetBetweenPagesDoNotShiftTheNextPage() {
        User sentinel = saved("sentinel", Role.STUDENT, AccountStatus.ACTIVE);
        List<User> pending = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            pending.add(pendingStudent("q" + i));
        }
        List<User> ordered = pending.stream().sorted(QUERY_ORDER).toList();

        List<User> first = after(sentinel, 3);
        assertThat(ids(first)).containsExactlyElementsOf(ids(ordered.subList(0, 3)));
        // The reconciler activates the whole first batch before asking for the next one.
        for (User user : first) {
            User fresh = stored(user);
            fresh.forceStatusForTest(AccountStatus.ACTIVE);
            users.saveAndFlush(fresh);
        }

        // With an offset of 3 this would skip the remaining rows; the cursor does not.
        List<User> second = after(first.getLast(), 3);

        assertThat(ids(second)).containsExactlyElementsOf(ids(ordered.subList(3, 6)));
    }

    @Test
    void theNullCursorOfTheFirstCallReturnsTheOldestPendingStudents() {
        pendingStudent("n0");
        pendingStudent("n1");

        List<User> firstTwo = after(null, 2);

        assertThat(firstTwo).hasSize(2)
                .allSatisfy(user -> assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE))
                .isSortedAccordingTo(QUERY_ORDER);
        assertThat(after(null, 1)).hasSize(1);
    }

    @Test
    void accountsTheReconcilerGaveUpOnAreSkippedUntilTheMarkIsCleared() {
        User sentinel = saved("sentinel", Role.STUDENT, AccountStatus.ACTIVE);
        User kept = pendingStudent("kept");
        User givenUp = pendingStudent("given-up");
        givenUp.giveUpReconcile(Instant.parse("2026-10-20T12:00:00Z"));
        users.saveAndFlush(givenUp);
        User keptToo = pendingStudent("kept-too");

        assertThat(ids(after(sentinel, 10))).containsExactlyElementsOf(
                ids(Stream.of(kept, keptToo).sorted(QUERY_ORDER).toList()));
        assertThat(stored(givenUp).getReconcileGivenUpAt()).isEqualTo(Instant.parse("2026-10-20T12:00:00Z"));

        // A new invitation code clears the mark: the account is scanned again.
        User resumed = stored(givenUp);
        resumed.resumeReconcile();
        users.saveAndFlush(resumed);

        assertThat(ids(after(sentinel, 10))).containsExactlyElementsOf(
                ids(Stream.of(kept, givenUp, keptToo).sorted(QUERY_ORDER).toList()));
    }
}
