package ar.edu.utn.frc.tup.p4.usersservice.shared.audit;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** Wires the {@link AuditHibernateListener} into Hibernate's event pipeline. */
@Configuration
public class AuditHibernateConfiguration {

    /**
     * @return the clock used to stamp audit fields, overridable as a bean in tests
     */
    @Bean
    Clock auditClock() {
        return Clock.systemUTC();
    }

    /**
     * @param entityManagerFactory used to reach the Hibernate session factory
     * @param listener the audit listener to register
     * @return a callback that registers {@code listener} for insert/update/delete
     */
    @Bean
    InitializingBean auditHibernateListenerRegistration(
            EntityManagerFactory entityManagerFactory,
            AuditHibernateListener listener) {
        return () -> {
            SessionFactoryImplementor sessionFactory =
                    entityManagerFactory.unwrap(SessionFactoryImplementor.class);
            EventListenerRegistry registry = sessionFactory.getServiceRegistry()
                    .getService(EventListenerRegistry.class);
            registry.appendListeners(EventType.PRE_INSERT, listener);
            registry.appendListeners(EventType.PRE_UPDATE, listener);
            registry.appendListeners(EventType.PRE_DELETE, listener);
        };
    }
}
