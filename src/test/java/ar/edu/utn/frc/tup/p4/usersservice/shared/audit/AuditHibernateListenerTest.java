package ar.edu.utn.frc.tup.p4.usersservice.shared.audit;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import org.hibernate.HibernateException;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.event.spi.PreDeleteEvent;
import org.hibernate.event.spi.PreInsertEvent;
import org.hibernate.event.spi.PreUpdateEvent;
import org.hibernate.persister.entity.EntityPersister;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the audit listener stamps on an insert and an update, who it attributes the change to,
 * what it refuses (a physical delete, a write outside a transaction) and what it leaves alone.
 * The copy of the previous row into the audit table is covered by {@code AuditIT}.
 */
class AuditHibernateListenerTest {

    private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");
    private static final String[] PROPERTIES = {"createdAt", "createdUser", "createdService", "createdTraceId",
        "updatedAt", "lastUpdatedUser", "lastUpdatedService", "lastUpdatedTraceId", "lockVersion", "name"};
    private static final String TRACE = "0123456789abcdef0123456789abcdef";

    @AuditedTable
    static class Audited extends BaseAuditableEntity { }

    static class NotAudited { }

    @AuditedTable
    static class NotAnAuditableEntity { }

    private final AuditHibernateListener listener =
            new AuditHibernateListener(Clock.fixed(NOW, ZoneOffset.UTC));
    private final SessionImplementor session = mock(SessionImplementor.class);

    @BeforeEach
    void inATransaction() {
        TransactionSynchronizationManager.initSynchronization();
        when(session.isTransactionInProgress()).thenReturn(true);
    }

    @AfterEach
    void clean() {
        TransactionSynchronizationManager.clear();
        TransactionSynchronizationManager.unbindResourceIfPossible("nothing");
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    private static EntityPersister persister(Class<?> mapped) {
        EntityPersister persister = mock(EntityPersister.class);
        when(persister.getMappedClass()).thenReturn((Class) mapped);
        when(persister.getEntityName()).thenReturn(mapped.getName());
        when(persister.getPropertyNames()).thenReturn(PROPERTIES);
        return persister;
    }

    private PreInsertEvent insert(Object entity, EntityPersister persister, Object[] state) {
        PreInsertEvent event = mock(PreInsertEvent.class);
        when(event.getEntity()).thenReturn(entity);
        when(event.getPersister()).thenReturn(persister);
        when(event.getState()).thenReturn(state);
        when(event.getSession()).thenReturn(session);
        when(event.getId()).thenReturn(1L);
        return event;
    }

    private PreUpdateEvent update(Object entity, EntityPersister persister, Object[] state) {
        PreUpdateEvent event = mock(PreUpdateEvent.class);
        when(event.getEntity()).thenReturn(entity);
        when(event.getPersister()).thenReturn(persister);
        when(event.getState()).thenReturn(state);
        when(event.getSession()).thenReturn(session);
        when(event.getId()).thenReturn(1L);
        return event;
    }

    private static void actAs(GatewayPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, "n/a", List.of()));
    }

    // ---- inserts ----

    @Test
    void anInsertStampsTheCreationAndTheFirstUpdateWithTheClockAndThePerson() {
        UUID person = UUID.randomUUID();
        actAs(new GatewayPrincipal("user", person, null));
        MDC.put("traceId", TRACE);
        Audited entity = new Audited();
        Object[] state = new Object[PROPERTIES.length];

        boolean veto = listener.onPreInsert(insert(entity, persister(Audited.class), state));

        assertThat(veto).isFalse();
        assertThat(state[0]).isEqualTo(NOW);
        assertThat(state[1]).isEqualTo(person);
        assertThat(state[2]).isNull();
        assertThat(state[3]).isEqualTo(TRACE);
        assertThat(state[4]).isEqualTo(NOW);
        assertThat(state[5]).isEqualTo(person);
        assertThat(state[8]).isEqualTo(0L);
        assertThat(entity.getCreatedAt()).isEqualTo(NOW);
        assertThat(entity.getCreatedUser()).isEqualTo(person);
        assertThat(entity.getCreatedTraceId()).isEqualTo(TRACE);
    }

    @Test
    void aServiceIsAttributedByItsIdAndNotAsAUser() {
        actAs(new GatewayPrincipal("service", UUID.randomUUID(), "course-service"));
        Audited entity = new Audited();

        listener.onPreInsert(insert(entity, persister(Audited.class), new Object[PROPERTIES.length]));

        assertThat(entity.getCreatedUser()).isNull();
        assertThat(entity.getCreatedService()).isEqualTo("course-service");
    }

    @Test
    void nobodyAndAnUnexpectedPrincipalLeaveTheActorEmpty() {
        Audited anonymous = new Audited();
        listener.onPreInsert(insert(anonymous, persister(Audited.class), new Object[PROPERTIES.length]));
        assertThat(anonymous.getCreatedUser()).isNull();
        assertThat(anonymous.getCreatedService()).isNull();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("just-a-string", "n/a", List.of()));
        Audited other = new Audited();
        listener.onPreInsert(insert(other, persister(Audited.class), new Object[PROPERTIES.length]));
        assertThat(other.getCreatedUser()).isNull();
        assertThat(other.getCreatedService()).isNull();
    }

    @Test
    void aTraceIdThatIsNotThirtyTwoLowercaseHexDigitsIsNotStored() {
        for (String bad : new String[] {"short", TRACE.toUpperCase(), TRACE + "0", "../../etc/passwd"}) {
            MDC.put("traceId", bad);
            Audited entity = new Audited();

            listener.onPreInsert(insert(entity, persister(Audited.class), new Object[PROPERTIES.length]));

            assertThat(entity.getCreatedTraceId()).as(bad).isNull();
        }
    }

    @Test
    void anEntityThatIsNotAuditedIsLeftAlone() {
        Object[] state = new Object[PROPERTIES.length];

        assertThat(listener.onPreInsert(insert(new NotAudited(), persister(NotAudited.class), state))).isFalse();
        assertThat(listener.onPreUpdate(update(new NotAudited(), persister(NotAudited.class), state))).isFalse();

        assertThat(state).containsOnly((Object) null);
    }

    @Test
    void anAuditedWriteOutsideATransactionIsRefused() {
        when(session.isTransactionInProgress()).thenReturn(false);

        assertThatThrownBy(() -> listener.onPreInsert(
                insert(new Audited(), persister(Audited.class), new Object[PROPERTIES.length])))
                .isInstanceOf(HibernateException.class).hasMessageContaining("inserts");
        assertThatThrownBy(() -> listener.onPreUpdate(
                update(new Audited(), persister(Audited.class), new Object[PROPERTIES.length])))
                .isInstanceOf(HibernateException.class).hasMessageContaining("updates");
    }

    @Test
    void anAuditedWriteWithoutSpringSynchronizationIsRefused() {
        TransactionSynchronizationManager.clearSynchronization();

        assertThatThrownBy(() -> listener.onPreInsert(
                insert(new Audited(), persister(Audited.class), new Object[PROPERTIES.length])))
                .isInstanceOf(HibernateException.class);
    }

    @Test
    void aTableThatDoesNotExtendTheAuditableBaseIsRefused() {
        assertThatThrownBy(() -> listener.onPreInsert(
                insert(new NotAnAuditableEntity(), persister(NotAnAuditableEntity.class),
                        new Object[PROPERTIES.length])))
                .isInstanceOf(HibernateException.class).hasMessageContaining("BaseAuditableEntity");
    }

    @Test
    void aPersisterMissingAnAuditPropertyIsRefused() {
        EntityPersister incomplete = persister(Audited.class);
        when(incomplete.getPropertyNames()).thenReturn(new String[] {"name"});

        assertThatThrownBy(() -> listener.onPreInsert(
                insert(new Audited(), incomplete, new Object[1])))
                .isInstanceOf(HibernateException.class).hasMessageContaining("createdAt");
    }

    // ---- updates ----

    @Test
    void anUpdateOfARowInsertedInTheSameTransactionKeepsTheCreationAndStampsTheChange() {
        UUID person = UUID.randomUUID();
        actAs(new GatewayPrincipal("user", person, null));
        EntityPersister persister = persister(Audited.class);
        Audited entity = new Audited();
        listener.onPreInsert(insert(entity, persister, new Object[PROPERTIES.length]));
        Object[] state = new Object[PROPERTIES.length];
        state[0] = Instant.parse("2020-01-01T00:00:00Z");

        boolean veto = listener.onPreUpdate(update(entity, persister, state));

        assertThat(veto).isFalse();
        assertThat(state[0]).isEqualTo(Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(state[4]).isEqualTo(NOW);
        assertThat(state[5]).isEqualTo(person);
        assertThat(entity.getLastUpdatedUser()).isEqualTo(person);
        verify(session, never()).doWork(org.mockito.ArgumentMatchers.any(org.hibernate.jdbc.Work.class));
    }

    // ---- deleting ----

    @Test
    void anAuditedRowIsNeverPhysicallyDeleted() {
        PreDeleteEvent event = mock(PreDeleteEvent.class);
        EntityPersister persister = persister(Audited.class);
        when(event.getPersister()).thenReturn(persister);

        assertThatThrownBy(() -> listener.onPreDelete(event))
                .isInstanceOf(HibernateException.class).hasMessageContaining("forbidden");
    }

    @Test
    void aRowThatIsNotAuditedMayBeDeleted() {
        PreDeleteEvent event = mock(PreDeleteEvent.class);
        EntityPersister persister = persister(NotAudited.class);
        when(event.getPersister()).thenReturn(persister);

        assertThat(listener.onPreDelete(event)).isFalse();
    }
}
