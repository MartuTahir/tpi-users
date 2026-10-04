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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
        codes = new InvitationCodeStore(ephemeral, new RegistrationProperties(List.of("utn.edu.ar"), Duration.ofDays(7)));
        reconciler = new PendingCourseReconciler(users, codes, roster, mails,
                mock(PlatformTransactionManager.class), new ReconcilerProperties(MAX_ATTEMPTS, BATCH_SIZE));
    }

    private User pendingStudent(String email) {
        User u = User.create("Ana", "Perez", email, "hash", Role.STUDENT, "v1");
        u.activate();
        when(users.findByIdAndDeletedAtIsNull(u.getId())).thenReturn(Optional.of(u));
        return u;
    }

    private void pending(User... students) {
        when(users.findByRoleAndAccountStatusAndDeletedAtIsNullOrderByCreatedAtAsc(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), any(Pageable.class)))
                .thenReturn(List.of(students));
    }

    @Test
    void activatesAndMailsOnMember() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.check("CODE", "a@utn.edu.ar")).thenReturn(RosterMembership.MEMBER);

        reconciler.reconcile();

        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        verify(users).save(u);
        verify(mails).send(eq(EmailType.WHITELISTING_RESOLVED), eq(u.getId()), eq("a@utn.edu.ar"), any());
    }

    @Test
    void countsAnAttemptWhenNotMember() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.check("CODE", "a@utn.edu.ar")).thenReturn(RosterMembership.NOT_MEMBER);

        reconciler.reconcile();
        reconciler.reconcile();

        assertThat(codes.attempts("a@utn.edu.ar")).isEqualTo(2);
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        verify(mails, never()).send(any(), any(), any(), any());
    }

    @Test
    void unavailableNeverSpendsAttempts() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.check("CODE", "a@utn.edu.ar")).thenReturn(RosterMembership.UNAVAILABLE);

        for (int i = 0; i < MAX_ATTEMPTS + 4; i++) {
            reconciler.reconcile();
        }

        assertThat(codes.attempts("a@utn.edu.ar")).isZero();
        verify(roster, times(MAX_ATTEMPTS + 4)).check("CODE", "a@utn.edu.ar");
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void skipsAUserWithoutACodeInRedis() {
        User u = pendingStudent("a@utn.edu.ar");
        pending(u);

        reconciler.reconcile();

        verify(roster, never()).check(any(), any());
        assertThat(u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void stopsCallingCoursesAfterMaxAttempts() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.check("CODE", "a@utn.edu.ar")).thenReturn(RosterMembership.NOT_MEMBER);

        for (int i = 0; i < MAX_ATTEMPTS + 4; i++) {
            reconciler.reconcile();
        }

        verify(roster, times(MAX_ATTEMPTS)).check("CODE", "a@utn.edu.ar");
    }

    @Test
    void aRosterLookupThatThrowsCountsAnAttempt() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.check("CODE", "a@utn.edu.ar")).thenThrow(new IllegalStateException("service token"));

        reconciler.reconcile();

        assertThat(codes.attempts("a@utn.edu.ar")).isEqualTo(1);
    }

    @Test
    void aRosterLookupThatAlwaysThrowsStopsAfterMaxAttempts() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.check("CODE", "a@utn.edu.ar")).thenThrow(new IllegalStateException("service token"));

        for (int i = 0; i < MAX_ATTEMPTS + 4; i++) {
            reconciler.reconcile();
        }

        verify(roster, times(MAX_ATTEMPTS)).check("CODE", "a@utn.edu.ar");
    }

    @Test
    void oneFailingUserDoesNotStopTheBatch() {
        User bad = pendingStudent("bad@utn.edu.ar");
        User good = pendingStudent("good@utn.edu.ar");
        redis.put("invitacion:bad@utn.edu.ar", "C1");
        redis.put("invitacion:good@utn.edu.ar", "C2");
        pending(bad, good);
        when(roster.check("C1", "bad@utn.edu.ar")).thenThrow(new IllegalStateException("boom"));
        when(roster.check("C2", "good@utn.edu.ar")).thenReturn(RosterMembership.MEMBER);

        reconciler.reconcile();

        assertThat(good.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void aRepositoryFailureDoesNotPropagateOutOfTheJob() {
        when(users.findByRoleAndAccountStatusAndDeletedAtIsNullOrderByCreatedAtAsc(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), any(Pageable.class)))
                .thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> reconciler.reconcile()).doesNotThrowAnyException();
    }

    @Test
    void scansTheNextPageWhenTheFirstPageHasNoCheckableUsers() {
        User checkable = pendingStudent("checkable@utn.edu.ar");
        redis.put("invitacion:checkable@utn.edu.ar", "CODE");
        when(roster.check("CODE", "checkable@utn.edu.ar")).thenReturn(RosterMembership.MEMBER);

        // Page 0 is full (batchSize) but every user lacks a code, so none counts
        // toward `checked`: the job must move on to page 1.
        List<User> skipPage = new ArrayList<>();
        for (int i = 0; i < BATCH_SIZE; i++) {
            skipPage.add(pendingStudent("skip-" + i + "@utn.edu.ar"));
        }
        when(users.findByRoleAndAccountStatusAndDeletedAtIsNullOrderByCreatedAtAsc(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), eq(PageRequest.of(0, BATCH_SIZE))))
                .thenReturn(skipPage);
        when(users.findByRoleAndAccountStatusAndDeletedAtIsNullOrderByCreatedAtAsc(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), eq(PageRequest.of(1, BATCH_SIZE))))
                .thenReturn(List.of(checkable));
        when(users.findByRoleAndAccountStatusAndDeletedAtIsNullOrderByCreatedAtAsc(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), eq(PageRequest.of(2, BATCH_SIZE))))
                .thenReturn(List.of());

        reconciler.reconcile();

        assertThat(checkable.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        verify(users).findByRoleAndAccountStatusAndDeletedAtIsNullOrderByCreatedAtAsc(
                eq(Role.STUDENT), eq(AccountStatus.PENDING_COURSE), eq(PageRequest.of(1, BATCH_SIZE)));
    }

    @Test
    void doesNotMailWhenAnotherInstanceAlreadyActivatedTheUser() {
        User u = pendingStudent("a@utn.edu.ar");
        redis.put("invitacion:a@utn.edu.ar", "CODE");
        pending(u);
        when(roster.check("CODE", "a@utn.edu.ar")).thenAnswer(i -> {
            u.activateAfterCourseValidation(); // the other instance wins the race
            return RosterMembership.MEMBER;
        });

        reconciler.reconcile();

        verify(mails, never()).send(any(), any(), any(), any());
    }
}
