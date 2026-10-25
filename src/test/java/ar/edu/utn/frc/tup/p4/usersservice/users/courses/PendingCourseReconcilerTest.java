package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.ReconcilerProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PendingCourseReconcilerTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_ORG_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final int MAX_ATTEMPTS = 3;

    private static final int BATCH_SIZE = 10;

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final CourseRosterClient roster = mock(CourseRosterClient.class);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final Map<String, String> redis = new HashMap<>();
    private EphemeralTokenService ephemeral;
    private InvitationCodeStore codes;
    private PendingCourseReconciler reconciler;

    @BeforeEach
    void setUp() {
        ephemeral = mock(EphemeralTokenService.class);
        when(ephemeral.find(anyString())).thenAnswer(i -> Optional.ofNullable(redis.get(i.<String>getArgument(0))));
        org.mockito.Mockito.doAnswer(i -> redis.put(i.getArgument(0), i.getArgument(1)))
                .when(ephemeral).save(anyString(), anyString(), any(Duration.class));
        when(roster.resolveRequestOrganization(any(), any())).thenAnswer(invocation -> {
            UUID reported = invocation.getArgument(0);
            UUID requested = invocation.getArgument(1);
            return reported != null ? reported : TUP_ID.equals(requested) ? TUP_ID : null;
        });
        // Match the atomic Redis scripts used by production.
        when(ephemeral.increment(anyString(), any(Duration.class))).thenAnswer(i -> {
            long next = Long.parseLong(redis.getOrDefault(i.<String>getArgument(0), "0")) + 1;
            redis.put(i.getArgument(0), Long.toString(next));
            return next;
        });
        when(ephemeral.decrement(anyString())).thenAnswer(i -> {
            String current = redis.get(i.<String>getArgument(0));
            if (current == null || Long.parseLong(current) <= 0) {
                return -1L;
            }
            long next = Long.parseLong(current) - 1;
            redis.put(i.getArgument(0), Long.toString(next));
            return next;
        });
        codes = new InvitationCodeStore(ephemeral, new RegistrationProperties(List.of("utn.edu.ar"), Duration.ofDays(7)));
        reconciler = new PendingCourseReconciler(users, codes, roster, mails,
                mock(PlatformTransactionManager.class), new ReconcilerProperties(MAX_ATTEMPTS, BATCH_SIZE),
                Clock.fixed(NOW, ZoneOffset.UTC), mock(UserUpsertedPublisher.class));
    }

    private User pendingStudent(String email) {
        return pendingStudent(TUP_ID, email);
    }

    private User pendingStudent(UUID organizationId, String email) {
        User u = User.createForOrganization(organizationId, "Ana", "Perez", email, "hash", Role.STUDENT, "v1");
        u.activate();
        when(users.findByIdAndDeletedAtIsNull(u.getId())).thenReturn(Optional.of(u));
        return u;
    }

    /** Like the query: a user the reconciler gave up on is no longer returned. */
    private void pending(User... students) {
        when(users.findReconcilableByRoleAndStatusAfter(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), any(), any(), any(Limit.class)))
                .thenAnswer(i -> List.of(students).stream().filter(u -> u.getReconcileGivenUpAt() == null).toList());
    }

    private static CourseRosterCheck result(RosterMembership membership) {
        return new CourseRosterCheck(membership, TUP_ID);
    }

    /**
     * Stands in for the table: answers each cursor query with the users that are still
     * PENDING_COURSE and come after the user the cursor points at, in creation order.
     * A user the reconciler activates or gives up on stops being returned, exactly as in
     * the database.
     *
     * @param table users in creation order
     * @return the ids received as the cursor, one per query, to assert how the scan moved
     */
    private List<UUID> pendingTable(List<User> table) {
        List<UUID> cursorIds = new ArrayList<>();
        when(users.findReconcilableByRoleAndStatusAfter(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), any(), any(), any(Limit.class)))
                .thenAnswer(invocation -> {
                    Instant afterCreatedAt = invocation.getArgument(2);
                    UUID afterId = invocation.getArgument(3);
                    Limit limit = invocation.getArgument(4);
                    cursorIds.add(afterId);
                    int from = 0;
                    if (afterId != null) {
                        assertThat(afterCreatedAt).as("the cursor carries the creation time too").isNotNull();
                        from = table.stream().map(User::getId).toList().indexOf(afterId) + 1;
                    }
                    return table.subList(from, table.size()).stream()
                            .filter(u -> u.getAccountStatus() == AccountStatus.PENDING_COURSE)
                            .filter(u -> u.getReconcileGivenUpAt() == null)
                            .limit(limit.max())
                            .toList();
                });
        return cursorIds;
    }

    @Test
    void activatesAndMailsOnMember() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.MEMBER));

        reconciler.reconcile();

        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        verify(users).save(u);
        verify(mails).send(eq(EmailType.WHITELISTING_RESOLVED), eq(u.getId()), eq("a@utn.edu.ar"), any());
    }

    @Test
    void checks_the_organization_previously_validated_for_a_pending_student() {
        User u = pendingStudent(OTHER_ORG_ID, "b@utn.edu.ar");
        redis.put("invitacion:" + OTHER_ORG_ID + ":b@utn.edu.ar", "CODE-B");
        pending(u);
        when(roster.checkScoped("CODE-B", "b@utn.edu.ar", OTHER_ORG_ID))
                .thenReturn(new CourseRosterCheck(RosterMembership.MEMBER, OTHER_ORG_ID));

        reconciler.reconcile();

        verify(roster).checkScoped("CODE-B", "b@utn.edu.ar", OTHER_ORG_ID);
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void countsAnAttemptWhenNotMember() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.NOT_MEMBER));

        reconciler.reconcile();
        reconciler.reconcile();

        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isEqualTo(2);
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        // Two definite answers out of three: the budget is not spent yet.
        assertThat(u.getReconcileGivenUpAt()).isNull();
        verify(mails, never()).send(any(), any(), any(), any());
    }

    @Test
    void unavailableNeverSpendsAttempts() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.UNAVAILABLE));

        for (int i = 0; i < MAX_ATTEMPTS + 4; i++) {
            reconciler.reconcile();
        }

        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isZero();
        verify(roster, times(MAX_ATTEMPTS + 4)).checkScoped("CODE", "a@utn.edu.ar", TUP_ID);
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(u.getReconcileGivenUpAt()).isNull();
    }

    @Test
    void givesUpOnAUserWithoutACodeInRedis() {
        User u = pendingStudent("a@utn.edu.ar");
        pending(u);

        reconciler.reconcile();

        verify(roster, never()).checkScoped(any(), any(), any());
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(u.getReconcileGivenUpAt()).isEqualTo(NOW);
        verify(users).save(u);
    }

    @Test
    void aGivenUpUserIsNotReadAgainOnLaterTicks() {
        User u = pendingStudent("a@utn.edu.ar");
        pending(u);

        reconciler.reconcile();
        reconciler.reconcile();
        reconciler.reconcile();

        verify(ephemeral, times(1)).find("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar");
        verify(users, times(1)).save(u);
    }

    @Test
    void givesUpOnAUserOutOfAttemptsAndStopsCountingForThem() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.NOT_MEMBER));

        for (int i = 0; i < MAX_ATTEMPTS + 4; i++) {
            reconciler.reconcile();
        }

        assertThat(u.getReconcileGivenUpAt()).isEqualTo(NOW);
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        // The last allowed attempt gets the definite answer and marks the user in that same
        // check; after that the user is never fetched again, so the counter stops at the budget.
        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isEqualTo(MAX_ATTEMPTS);
        verify(roster, times(MAX_ATTEMPTS)).checkScoped("CODE", "a@utn.edu.ar", TUP_ID);
    }

    @Test
    void aReservationPastTheBudgetNeverMarksTheAccountAndGivesItselfBack() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        // The last attempt is already held, by a call in flight or one already spent.
        redis.put("invitacion-intentos:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", Integer.toString(MAX_ATTEMPTS));
        pending(u);

        reconciler.reconcile();
        reconciler.reconcile();

        verify(roster, never()).check(any(), any());
        assertThat(u.getReconcileGivenUpAt()).isNull();
        // Each overshoot returned its own reservation: the counter does not creep upwards.
        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    void anOutageOnTheLastAttemptIsNotSpentEvenWhenAnotherInstanceTickedMeanwhile() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        redis.put("invitacion-intentos:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", Integer.toString(MAX_ATTEMPTS - 1));
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenAnswer(i -> {
            // Another instance ticks while this call is in flight: it reserves a value past the
            // budget. It must not mark the account, because this call is about to be refunded.
            reconciler.reconcile();
            return result(RosterMembership.UNAVAILABLE);
        });

        reconciler.reconcile();

        assertThat(u.getReconcileGivenUpAt()).isNull();
        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isEqualTo(MAX_ATTEMPTS - 1);
        verify(roster, times(1)).checkScoped("CODE", "a@utn.edu.ar", TUP_ID);
    }

    @Test
    void aMarkThatDoesNotStickOnTheLastAttemptGivesTheAttemptBackAndIsRetried() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        redis.put("invitacion-intentos:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", Integer.toString(MAX_ATTEMPTS - 1));
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.NOT_MEMBER));
        // The first write fails before touching the row, the second one goes through.
        when(users.findByIdAndDeletedAtIsNull(u.getId()))
                .thenThrow(new IllegalStateException("db down"))
                .thenReturn(Optional.of(u));

        reconciler.reconcile();

        // The write failed: no mark, and the attempt is back so someone holds the last one again.
        assertThat(u.getReconcileGivenUpAt()).isNull();
        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isEqualTo(MAX_ATTEMPTS - 1);

        reconciler.reconcile();

        assertThat(u.getReconcileGivenUpAt()).isEqualTo(NOW);
        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    void givesUpOnlyAsManyUsersWithoutACodeAsTheBatchSizePerTick() {
        // The first tick after a deploy meets the whole backlog of expired accounts: each mark is
        // its own transaction and audit row, so a tick marks at most batchSize of them.
        List<User> table = new ArrayList<>();
        for (int i = 0; i < BATCH_SIZE + 2; i++) {
            table.add(pendingStudent("expired-" + i + "@utn.edu.ar"));
        }
        User checkable = pendingStudent("checkable@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:checkable@utn.edu.ar", "CODE");
        when(roster.checkScoped("CODE", "checkable@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.MEMBER));
        table.add(checkable);
        pendingTable(table);

        reconciler.reconcile();

        long marked = table.stream().filter(u -> u.getReconcileGivenUpAt() != null).count();
        assertThat(marked).isEqualTo(BATCH_SIZE);
        // The users past the cap do not hold back the one who can be checked...
        assertThat(checkable.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);

        reconciler.reconcile();

        // ...and the next tick finishes the backlog.
        assertThat(table.subList(0, BATCH_SIZE + 2))
                .allSatisfy(u -> assertThat(u.getReconcileGivenUpAt()).isEqualTo(NOW));
    }

    @Test
    void doesNotGiveUpOnAUserActivatedMeanwhile() {
        User u = pendingStudent("a@utn.edu.ar");
        pending(u);
        User activated = User.create("Ana", "Perez", "a@utn.edu.ar", "hash", Role.STUDENT, "v1");
        activated.forceStatusForTest(AccountStatus.ACTIVE);
        when(users.findByIdAndDeletedAtIsNull(u.getId())).thenReturn(Optional.of(activated));

        reconciler.reconcile();

        assertThat(activated.getReconcileGivenUpAt()).isNull();
        verify(users, never()).save(any());
    }

    @Test
    void stopsCallingCoursesAfterMaxAttempts() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.NOT_MEMBER));

        for (int i = 0; i < MAX_ATTEMPTS + 4; i++) {
            reconciler.reconcile();
        }

        verify(roster, times(MAX_ATTEMPTS)).checkScoped("CODE", "a@utn.edu.ar", TUP_ID);
    }

    @Test
    void aRosterLookupThatThrowsCountsAnAttempt() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenThrow(new IllegalStateException("service token"));

        reconciler.reconcile();

        assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).isEqualTo(1);
    }

    @Test
    void aRosterLookupThatAlwaysThrowsStopsAfterMaxAttempts() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenThrow(new IllegalStateException("service token"));

        for (int i = 0; i < MAX_ATTEMPTS + 4; i++) {
            reconciler.reconcile();
        }

        verify(roster, times(MAX_ATTEMPTS)).checkScoped("CODE", "a@utn.edu.ar", TUP_ID);
        assertThat(u.getReconcileGivenUpAt()).isEqualTo(NOW);
    }

    @Test
    void oneFailingUserDoesNotStopTheBatch() {
        User bad = pendingStudent("bad@utn.edu.ar");
        User good = pendingStudent("good@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:bad@utn.edu.ar", "C1");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:good@utn.edu.ar", "C2");
        pending(bad, good);
        when(roster.checkScoped("C1", "bad@utn.edu.ar", TUP_ID)).thenThrow(new IllegalStateException("boom"));
        when(roster.checkScoped("C2", "good@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.MEMBER));

        reconciler.reconcile();

        assertThat(good.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void aRepositoryFailureDoesNotPropagateOutOfTheJob() {
        when(users.findReconcilableByRoleAndStatusAfter(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), any(), any(), any(Limit.class)))
                .thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> reconciler.reconcile()).doesNotThrowAnyException();
    }

    @Test
    void scansTheNextBatchOnceWhenTheFirstBatchHasNoCheckableUsers() {
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:checkable@utn.edu.ar", "CODE");
        when(roster.checkScoped("CODE", "checkable@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.MEMBER));

        // The first batch is full (batchSize) but every user lacks a code, so none counts
        // toward `checked`: the job must move on to the next batch. Each of them is given
        // up on as it is walked over, so this walk happens once, not on every tick.
        List<User> table = new ArrayList<>();
        for (int i = 0; i < BATCH_SIZE; i++) {
            table.add(pendingStudent("skip-" + i + "@utn.edu.ar"));
        }
        User checkable = pendingStudent("checkable@utn.edu.ar");
        table.add(checkable);
        List<UUID> cursorIds = pendingTable(table);

        reconciler.reconcile();

        assertThat(checkable.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        // First query from the start, second one after the last user of the first batch.
        assertThat(cursorIds).containsExactly(null, table.get(BATCH_SIZE - 1).getId());
        assertThat(table.subList(0, BATCH_SIZE))
                .allSatisfy(u -> assertThat(u.getReconcileGivenUpAt()).isEqualTo(NOW));

        cursorIds.clear();
        reconciler.reconcile();

        // The next tick finds nothing left to walk: a single, empty query.
        assertThat(cursorIds).containsExactly((UUID) null);
    }

    @Test
    void usersActivatedDuringTheTickDoNotMakeTheScanSkipAnyone() {
        // Five users without a code come first: they are scanned but never counted, so the
        // scan has to go on to a second batch after the first five coded users activate.
        // An offset would then land five users too far, because those five just left the set.
        List<User> table = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            table.add(pendingStudent("nocode-" + i + "@utn.edu.ar"));
        }
        List<User> coded = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            User u = pendingStudent("coded-" + i + "@utn.edu.ar");
            redis.put("invitacion:00000000-0000-4000-8000-000000000001:" + u.getEmail(), "CODE-" + i);
            when(roster.checkScoped("CODE-" + i, u.getEmail(), TUP_ID)).thenReturn(result(RosterMembership.MEMBER));
            coded.add(u);
            table.add(u);
        }
        pendingTable(table);

        reconciler.reconcile();

        // The tick checks exactly the first batchSize eligible users, in order, none skipped.
        for (int i = 0; i < BATCH_SIZE; i++) {
            verify(roster).checkScoped("CODE-" + i, coded.get(i).getEmail(), TUP_ID);
            assertThat(coded.get(i).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        }
        for (int i = BATCH_SIZE; i < coded.size(); i++) {
            verify(roster, never()).checkScoped("CODE-" + i, coded.get(i).getEmail(), TUP_ID);
            assertThat(coded.get(i).getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        }
    }

    @Test
    void doesNotMailWhenAnotherInstanceAlreadyActivatedTheUser() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenAnswer(i -> {
            u.activateAfterCourseValidation(); // the other instance wins the race
            return result(RosterMembership.MEMBER);
        });

        reconciler.reconcile();

        verify(mails, never()).send(any(), any(), any(), any());
    }

    @Test
    void reservesTheAttemptBeforeCallingCourses() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.checkScoped("CODE", "a@utn.edu.ar", TUP_ID)).thenAnswer(i -> {
            assertThat(codes.attempts(TUP_ID, "a@utn.edu.ar")).as("counted before the call").isEqualTo(1);
            return RosterMembership.NOT_MEMBER;
        });

        reconciler.reconcile();

        verify(roster).checkScoped("CODE", "a@utn.edu.ar", TUP_ID);
    }

    @Test
    void aRedisFailureWhileReservingSkipsTheCallThisTick() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:a@utn.edu.ar", "CODE");
        pending(u);
        when(ephemeral.increment(anyString(), any(Duration.class))).thenThrow(new IllegalStateException("redis down"));

        assertThatCode(() -> reconciler.reconcile()).doesNotThrowAnyException();

        verify(roster, never()).check(any(), any());
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        // Redis failing is not the budget running out: the user is tried again next tick.
        assertThat(u.getReconcileGivenUpAt()).isNull();
    }
}
