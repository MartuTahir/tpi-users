package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl.RedisTokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.LockoutProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxDeliveryStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAdmissionController;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAuthority;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionRevocationDelivery;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mysql.MySQLContainer;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Actual SQL transactions, actual outbox persistence and Redis; no full application or shared stack. */
class SessionAuthorityIntegrityIT {
    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379);
    private static AnnotationConfigApplicationContext context;
    private static LettuceConnectionFactory connection;
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private SessionAuthority authority;
    private RedisTokenStore tokens;
    private SessionAdmissionController admission;
    private SessionRevocationDelivery delivery;
    private UUID user;

    @BeforeAll
    static void start() {
        MYSQL.start();
        REDIS.start();
        context = new AnnotationConfigApplicationContext(Database.class);
        JdbcTemplate database = context.getBean(JdbcTemplate.class);
        database.execute("CREATE TABLE users (id CHAR(36) PRIMARY KEY, deleted_at DATETIME NULL, role VARCHAR(50))");
        database.execute("CREATE TABLE users_audit (id CHAR(36))");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V211__session_authority_epoch.sql"))
                .execute(context.getBean(DataSource.class));
        connection = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(500)).build());
        connection.afterPropertiesSet();
    }

    @AfterAll
    static void stop() {
        if (context != null) {
            context.close();
        }
        if (connection != null) {
            connection.destroy();
        }
        REDIS.stop();
        MYSQL.stop();
    }

    @BeforeEach
    void setup() {
        jdbc = context.getBean(JdbcTemplate.class);
        transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        authority = context.getBean(SessionAuthority.class);
        var redis = new StringRedisTemplate(connection);
        var json = JsonMapper.builder().findAndAddModules().build();
        tokens = new RedisTokenStore(redis, json, mock(LockoutProperties.class));
        tokens.setAuthority(authority);
        admission = new SessionAdmissionController(tokens, authority);
        delivery = new SessionRevocationDelivery(redis, json);
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id, role) VALUES (?, 'ADMIN')", user.toString());
    }

    @Test
    void allPoolSlotsCanCheckAuthorityWithoutAcquiringNestedConnections() throws Exception {
        CountDownLatch bothHoldConnection = new CountDownLatch(2);
        try (var nodes = Executors.newFixedThreadPool(2)) {
            var login = (java.util.concurrent.Callable<Void>) () -> {
                transaction.executeWithoutResult(status -> {
                    jdbc.queryForObject("SELECT auth_epoch FROM users WHERE id = ?", Long.class, user.toString());
                    bothHoldConnection.countDown();
                    try {
                        assertThat(bothHoldConnection.await(5, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException exception) {
                        throw new IllegalStateException(exception);
                    }
                    authority.require(user, 0);
                });
                return null;
            };
            var first = nodes.submit(login);
            var second = nodes.submit(login);
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(((HikariDataSource) context.getBean(DataSource.class)).getHikariPoolMXBean()
                .getActiveConnections()).isZero();
    }

    @Test
    void currentReadRejectsEpochFromAnExistingRepeatableReadSnapshot() throws Exception {
        try (var node = Executors.newSingleThreadExecutor()) {
            transaction.executeWithoutResult(status -> {
                assertThat(jdbc.queryForObject("SELECT auth_epoch FROM users WHERE id = ?", Long.class,
                        user.toString())).isZero();
                try {
                    node.submit(() -> authority.revoke(user)).get(10, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
                assertThat(jdbc.queryForObject("SELECT auth_epoch FROM users WHERE id = ?", Long.class,
                        user.toString())).isZero(); // MySQL consistent snapshot is still old.
                assertThatThrownBy(() -> authority.require(user, 0)).isInstanceOf(RuntimeException.class);
                status.setRollbackOnly();
            });
        }
    }

    @Test
    void loginCapturedBeforeCommitCannotSurviveEvenWhenItSavesAfterCleanup() throws Exception {
        UUID oldSid = UUID.randomUUID();
        CountDownLatch captured = new CountDownLatch(1);
        CountDownLatch committed = new CountDownLatch(1);
        try (var node = Executors.newSingleThreadExecutor()) {
            var oldLogin = node.submit(() -> {
                long oldEpoch = authority.current(user);
                captured.countDown();
                assertThat(committed.await(10, TimeUnit.SECONDS)).isTrue();
                save(oldSid, oldEpoch); // deliberately reproduce the worst possible late writer
                return admission.admit(user, oldSid.toString()).active();
            });
            assertThat(captured.await(10, TimeUnit.SECONDS)).isTrue();
            authority.revoke(user);
            delivery.deliver(intent()); // cleanup completes BEFORE the old SID exists
            committed.countDown();
            assertThat(oldLogin.get(10, TimeUnit.SECONDS)).isFalse();
        }
        assertThatThrownBy(() -> tokens.requireAuthority(user, oldSid.toString(), 0))
                .isInstanceOf(RuntimeException.class);
        UUID newSid = UUID.randomUUID();
        save(newSid, 1);
        assertThat(admission.admit(user, newSid.toString()).active()).isTrue();
        delivery.deliver(intent());
        delivery.deliver(intent());
        assertThat(tokens.findSession(user, oldSid.toString())).isEmpty();
        assertThat(tokens.findSession(user, newSid.toString())).isPresent();
    }

    @Test
    void committedAuthorityAndIntentSurviveRedisFailureAndWorkerRecreation() throws Exception {
        UUID oldSid = UUID.randomUUID();
        save(oldSid, 0);
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE users SET role = 'STUDENT' WHERE id = ?", user.toString());
            authority.revoke(user);
        });
        // The process can disappear here: SQL contains both facts and no callback is required.
        assertThat(authority.current(user)).isEqualTo(1);
        assertThat(admission.admit(user, oldSid.toString()).active()).isFalse();
        var failedRedis = mock(StringRedisTemplate.class);
        org.mockito.Mockito.when(failedRedis.opsForZSet()).thenThrow(new IllegalStateException("Redis unavailable"));
        var failedWorker = new SessionRevocationDelivery(failedRedis, JsonMapper.builder().build());
        assertThatThrownBy(() -> failedWorker.deliver(intent())).isInstanceOf(IllegalStateException.class);
        UUID newSid = UUID.randomUUID();
        save(newSid, 1);
        var restarted = new SessionRevocationDelivery(new StringRedisTemplate(connection), JsonMapper.builder().build());
        restarted.deliver(intent());
        restarted.deliver(intent());
        assertThat(tokens.findSession(user, oldSid.toString())).isEmpty();
        assertThat(admission.admit(user, newSid.toString()).active()).isTrue();
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, user.toString()))
                .isEqualTo("STUDENT");
    }

    @Test
    void rollbackErasesBothFenceAndIntent() {
        transaction.executeWithoutResult(status -> {
            authority.revoke(user);
            status.setRollbackOnly();
        });
        assertThat(authority.current(user)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?",
                Integer.class, user.toString())).isZero();
    }

    @Test
    void reorderedRepeatedRevocationsNeverDeleteNewestEpoch() throws Exception {
        authority.revoke(user);
        String first = intent();
        authority.revoke(user);
        UUID sid = UUID.randomUUID();
        save(sid, 2);
        delivery.deliver(first);
        assertThat(admission.admit(user, sid.toString()).active()).isTrue();
        assertThatThrownBy(() -> tokens.requireAuthority(user, null, 1)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void realInfrastructureOutagesCannotReuseAPriorAdmission() {
        UUID sid = UUID.randomUUID();
        save(sid, 0);
        assertThat(admission.admit(user, sid.toString()).active()).isTrue();
        var docker = REDIS.getDockerClient();
        docker.pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            assertThatThrownBy(() -> admission.admit(user, sid.toString())).isInstanceOf(RuntimeException.class);
        } finally {
            docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
        assertThat(admission.admit(user, sid.toString()).active()).isTrue();
        docker.pauseContainerCmd(MYSQL.getContainerId()).exec();
        try {
            assertThatThrownBy(() -> admission.admit(user, sid.toString())).isInstanceOf(RuntimeException.class);
        } finally {
            docker.unpauseContainerCmd(MYSQL.getContainerId()).exec();
        }
        assertThat(admission.admit(user, sid.toString()).active()).isTrue();
    }

    @Test
    void leasedWorkerPersistsFailureAndAcknowledgesRecoveryWithoutKafka() {
        UUID sid = UUID.randomUUID();
        save(sid, 0);
        authority.revoke(user);
        var store = context.getBean(OutboxDeliveryStore.class);
        var claim = store.claimBatch(100).stream().filter(row -> row.messageKey().equals(user.toString()))
                .findFirst().orElseThrow();
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        var publisher = new OutboxEventPublisher(store, kafka);
        publisher.setRevocations(delivery);
        var docker = REDIS.getDockerClient();
        docker.pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            publisher.publish(claim);
        } finally {
            docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
        assertThat(jdbc.queryForObject("SELECT status FROM outbox_events WHERE outbox_id = ?",
                String.class, claim.outboxId().toString())).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT attempts FROM outbox_events WHERE outbox_id = ?",
                Integer.class, claim.outboxId().toString())).isEqualTo(1);
        // Advance eligibility, not wall time; the real retry and lease queries still run.
        jdbc.update("UPDATE outbox_events SET next_attempt_at = NULL WHERE outbox_id = ?",
                claim.outboxId().toString());
        var retry = store.claimBatch(100).stream().filter(row -> row.outboxId().equals(claim.outboxId()))
                .findFirst().orElseThrow();
        var restarted = new OutboxEventPublisher(store, kafka);
        restarted.setRevocations(delivery);
        restarted.publish(retry);
        restarted.publish(retry); // stale duplicate lease cannot acknowledge or execute again
        assertThat(jdbc.queryForObject("SELECT status FROM outbox_events WHERE outbox_id = ?",
                String.class, claim.outboxId().toString())).isEqualTo("PUBLISHED");
        assertThat(tokens.findSession(user, sid.toString())).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(kafka);
    }

    private void save(UUID sid, long epoch) {
        Instant now = Instant.now();
        tokens.saveSession(user, new TokenStore.SessionData(sid.toString(), null, null, null, null, null,
                now, now, epoch), Duration.ofDays(30));
    }

    private String intent() {
        return jdbc.queryForObject("SELECT payload FROM outbox_events WHERE aggregate_id = ? ORDER BY created_at LIMIT 1",
                String.class, user.toString());
    }

    @Configuration
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = OutboxRepository.class)
    static class Database {
        @Bean
        DataSource dataSource() {
            var config = new HikariConfig();
            config.setJdbcUrl(MYSQL.getJdbcUrl() + "?connectTimeout=1000&socketTimeout=1000");
            config.setUsername(MYSQL.getUsername());
            config.setPassword(MYSQL.getPassword());
            config.setMaximumPoolSize(2);
            config.setMinimumIdle(2);
            config.setConnectionTimeout(500);
            return new HikariDataSource(config);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource source) {
            return new JdbcTemplate(source);
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(source);
            factory.setPackagesToScan(OutboxEvent.class.getPackageName());
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }

        @Bean
        SessionAuthority sessionAuthority(JdbcTemplate jdbc, EntityManagerFactory factory, OutboxRepository outbox) {
            return new SessionAuthority(jdbc, factory, outbox);
        }

        @Bean
        OutboxDeliveryStore deliveryStore(OutboxRepository outbox) {
            return new OutboxDeliveryStore(outbox, Duration.ofMinutes(5), Duration.ofSeconds(3),
                    Duration.ofMinutes(5), Duration.ofHours(24), new SimpleMeterRegistry());
        }
    }
}
