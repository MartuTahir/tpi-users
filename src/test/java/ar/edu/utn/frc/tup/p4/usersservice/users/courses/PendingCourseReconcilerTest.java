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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.Instant;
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

    private final UserRepository users = mock(UserRepository.class);
    private final CourseRosterClient roster = mock(CourseRosterClient.class);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final Map<String, String> redis = new HashMap<>();
    private InvitationCodeStore codes;
    private PendingCourseReconciler reconciler;

    @BeforeEach
    void setUp() {
        EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
        when(ephemeral.find(anyString())).thenAnswer(i -> Optional.ofNullable(redis.get(i.<String>getArgument(0))));
        org.mockito.Mockito.doAnswer(i -> redis.put(i.getArgument(0), i.getArgument(1)))
                .when(ephemeral).save(anyString(), anyString(), any(Duration.class));
        when(roster.resolveRequestOrganization(any(), any())).thenAnswer(invocation -> {
            UUID reported = invocation.getArgument(0);
            UUID requested = invocation.getArgument(1);
            return reported != null ? reported : TUP_ID.equals(requested) ? TUP_ID : null;
        });
        codes = new InvitationCodeStore(ephemeral, new RegistrationProperties(List.of("utn.edu.ar"), Duration.ofDays(7)));
        reconciler = new PendingCourseReconciler(users, codes, roster, mails,
                mock(PlatformTransactionManager.class), new ReconcilerProperties(MAX_ATTEMPTS, BATCH_SIZE));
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

    private void pending(User... students) {
        when(users.findActiveByRoleAndStatusAfter(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), any(), any(), any(Limit.class)))
                .thenReturn(List.of(students));
    }

    private static CourseRosterCheck result(RosterMembership membership) {
        return new CourseRosterCheck(membership, TUP_ID);
    }

    /**
     * Stands in for the table: answers each cursor query with the users that are still
     * PENDING_COURSE and come after the user the cursor points at, in creation order.
     * A user the reconciler activates stops being returned, exactly as in the database.
     *
     * @param table users in creation order
     * @return the ids received as the cursor, one per query, to assert how the scan moved
     */
    private List<UUID> pendingTable(List<User> table) {
        List<UUID> cursorIds = new ArrayList<>();
        when(users.findActiveByRoleAndStatusAfter(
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
    }

    @Test
    void skipsAUserWithoutACodeInRedis() {
        User u = pendingStudent("a@utn.edu.ar");
        pending(u);

        reconciler.reconcile();

        verify(roster, never()).checkScoped(any(), any(), any());
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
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
        when(users.findActiveByRoleAndStatusAfter(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), any(), any(), any(Limit.class)))
                .thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> reconciler.reconcile()).doesNotThrowAnyException();
    }

    @Test
    void scansTheNextBatchWhenTheFirstBatchHasNoCheckableUsers() {
        redis.put("invitacion:00000000-0000-4000-8000-000000000001:checkable@utn.edu.ar", "CODE");
        when(roster.checkScoped("CODE", "checkable@utn.edu.ar", TUP_ID)).thenReturn(result(RosterMembership.MEMBER));

        // The first batch is full (batchSize) but every user lacks a code, so none counts
        // toward `checked`: the job must move on to the next batch.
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
}
