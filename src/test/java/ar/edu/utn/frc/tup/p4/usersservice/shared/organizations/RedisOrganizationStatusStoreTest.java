package ar.edu.utn.frc.tup.p4.usersservice.shared.organizations;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisOrganizationStatusStoreTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisOrganizationStatusStore store = new RedisOrganizationStatusStore(redis);

    @Test
    void writes_the_status_key_without_an_expiration() {
        UUID organizationId = UUID.randomUUID();
        when(redis.opsForValue()).thenReturn(values);

        store.write(organizationId, "SUSPENDED");

        verify(values).set(RedisOrganizationStatusStore.key(organizationId), "SUSPENDED");
    }
}
