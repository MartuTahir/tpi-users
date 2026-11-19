package ar.edu.utn.frc.tup.p4.usersservice.shared.notes;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.notes.Note;
import com.redis.testcontainers.RedisContainer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class RedisNoteStoreIT {
    private static final RedisContainer REDIS = new RedisContainer(DockerImageName.parse("redis:7-alpine"));
    private static LettuceConnectionFactory connection;
    private static StringRedisTemplate redis;
    private static RedisNoteStore store;

    @BeforeAll
    static void start() {
        REDIS.start();
        connection = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connection.afterPropertiesSet();
        redis = new StringRedisTemplate(connection);
        store = new RedisNoteStore(redis, JsonMapper.builder().build());
    }

    @AfterAll
    static void stop() {
        if (connection != null) {
            connection.destroy();
        }
        REDIS.stop();
    }

    @Test
    void replacementIsSingleNativeExpiringKeyAndRefreshesTtl() {
        UUID owner = UUID.randomUUID();
        Note first = note(owner, "first");
        store.save(first);
        String key = "notes:v1:author:" + owner;
        assertThat(redis.getExpire(key)).isBetween(86390L, 86400L);
        redis.expire(key, Duration.ofSeconds(60));
        Note second = note(owner, "second 👩🏽‍💻");
        store.save(second);
        assertThat(store.read(List.of(owner))).containsExactly(second);
        assertThat(redis.getExpire(key)).isBetween(86390L, 86400L);
    }

    @Test
    void staleAndConcurrentDeletesCannotRemoveNewerReplacement() throws Exception {
        UUID owner = UUID.randomUUID();
        Note old = note(owner, "old");
        Note replacement = note(owner, "new");
        store.save(old);
        store.save(replacement);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var deletes = java.util.stream.IntStream.range(0, 40)
                    .mapToObj(i -> executor.submit(() -> store.delete(owner, old.id()))).toList();
            for (var delete : deletes) {
                delete.get();
            }
        }
        assertThat(store.read(List.of(owner))).containsExactly(replacement);
        store.delete(owner, replacement.id());
        store.delete(owner, replacement.id());
        assertThat(store.read(List.of(owner))).isEmpty();
    }

    @Test
    void redisPhysicallyExpiresWithoutAnyCleanupOrIndex() {
        UUID owner = UUID.randomUUID();
        store.save(note(owner, "temporary"));
        redis.expire("notes:v1:author:" + owner, Duration.ofMillis(30));
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertThat(store.read(List.of(owner))).isEmpty());
        store.delete(owner, UUID.randomUUID());
    }

    @Test
    void rateBudgetsAreSeparateBoundedAndNativeExpiring() {
        UUID owner = UUID.randomUUID();
        for (int i = 0; i < 10; i++) {
            store.throttle(owner, true);
        }
        assertThatThrownBy(() -> store.throttle(owner, true)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.getStatus().value()).isEqualTo(429));
        store.throttle(owner, false);
        assertThat(redis.getExpire("notes:v1:rate:write:" + owner)).isBetween(1L, 60L);
        assertThat(redis.getExpire("notes:v1:rate:read:" + owner)).isBetween(1L, 60L);
    }

    private Note note(UUID owner, String text) {
        Instant now = Instant.now();
        return new Note(UUID.randomUUID(), owner, text, now, now.plus(Duration.ofHours(24)));
    }
}
