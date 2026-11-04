package ar.edu.utn.frc.tup.p4.usersservice.shared.organizations;

import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore.WriteResult;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RedisOrganizationStatusStoreTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisOrganizationStatusStore store = new RedisOrganizationStatusStore(redis);

    @Test
    void writes_the_gateway_key_and_the_companion_revision_key_in_one_script() {
        UUID organizationId = UUID.randomUUID();
        when(redis.execute(any(RedisScript.class), any(List.class), any(), any())).thenReturn(2L);

        WriteResult result = store.write(organizationId, "SUSPENDED", 42L);

        assertThat(result).isEqualTo(WriteResult.WRITTEN);
        verify(redis).execute(any(RedisScript.class),
                eq(List.of(RedisOrganizationStatusStore.key(organizationId),
                        RedisOrganizationStatusStore.revisionKey(organizationId))),
                eq("SUSPENDED"), eq("42"));
    }

    @Test
    void keeps_the_gateway_key_format() {
        UUID organizationId = UUID.fromString("11111111-1111-1111-1111-111111111111");

        assertThat(RedisOrganizationStatusStore.key(organizationId))
                .isEqualTo("organization:11111111-1111-1111-1111-111111111111:status");
    }

    @Test
    void maps_the_script_result_to_the_write_outcome() {
        UUID organizationId = UUID.randomUUID();
        when(redis.execute(any(RedisScript.class), any(List.class), any(), any())).thenReturn(0L, 1L);

        assertThat(store.write(organizationId, "ACTIVE", 1L)).isEqualTo(WriteResult.STALE);
        assertThat(store.write(organizationId, "ACTIVE", 1L)).isEqualTo(WriteResult.UNCHANGED);
    }

    @Test
    void rejects_a_status_the_gateway_does_not_understand() {
        assertThatThrownBy(() -> store.write(UUID.randomUUID(), "DELETED", 1L))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(redis);
    }
}
