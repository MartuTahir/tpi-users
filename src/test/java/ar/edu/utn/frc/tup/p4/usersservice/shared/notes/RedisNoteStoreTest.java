package ar.edu.utn.frc.tup.p4.usersservice.shared.notes;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RedisNoteStoreTest {
    @Test
    void redisOutageIsStableTyped503AndPreservesTheCause() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        RedisConnectionFailureException unavailable = new RedisConnectionFailureException("test outage");
        when(values.multiGet(any())).thenThrow(unavailable);
        RedisNoteStore store = new RedisNoteStore(redis, JsonMapper.builder().build());
        assertThatThrownBy(() -> store.read(List.of(UUID.randomUUID())))
                .isInstanceOfSatisfying(ApiException.class, problem -> {
                    assertThat(problem.getStatus().value()).isEqualTo(503);
                    assertThat(problem.getType()).isEqualTo(ErrorTypes.NOTES_UNAVAILABLE);
                    assertThat(problem.getCause()).isSameAs(unavailable);
                });
    }
}
