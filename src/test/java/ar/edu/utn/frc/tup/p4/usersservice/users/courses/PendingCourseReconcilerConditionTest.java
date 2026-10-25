package ar.edu.utn.frc.tup.p4.usersservice.users.courses;

import ar.edu.utn.frc.tup.p4.usersservice.config.ReconcilerProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Proves the reconciler bean honours {@code users.courses.reconcile-enabled}:
 * absent when the flag is false, present otherwise (default included).
 */
class PendingCourseReconcilerConditionTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(UserRepository.class, () -> mock(UserRepository.class))
            .withBean(InvitationCodeStore.class, () -> mock(InvitationCodeStore.class))
            .withBean(CourseRosterClient.class, () -> mock(CourseRosterClient.class))
            .withBean(NotificationEventPublisher.class, () -> mock(NotificationEventPublisher.class))
            .withBean(UserUpsertedPublisher.class, () -> mock(UserUpsertedPublisher.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
            .withBean(ReconcilerProperties.class, () -> new ReconcilerProperties(12, 50))
            .withBean("auditClock", Clock.class, Clock::systemUTC)
            .withUserConfiguration(ImportReconciler.class);

    @Configuration(proxyBeanMethods = false)
    @Import(PendingCourseReconciler.class)
    static class ImportReconciler { }

    @Test
    void theBeanIsAbsentWhenTheFlagIsFalse() {
        runner.withPropertyValues("users.courses.reconcile-enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(PendingCourseReconciler.class));
    }

    @Test
    void theBeanIsPresentByDefault() {
        runner.run(context -> assertThat(context).hasSingleBean(PendingCourseReconciler.class));
    }

    @Test
    void theBeanIsPresentWhenTheFlagIsTrue() {
        runner.withPropertyValues("users.courses.reconcile-enabled=true")
                .run(context -> assertThat(context).hasSingleBean(PendingCourseReconciler.class));
    }
}
