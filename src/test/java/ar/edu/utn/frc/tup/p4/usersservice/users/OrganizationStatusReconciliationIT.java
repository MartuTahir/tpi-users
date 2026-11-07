package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore.WriteResult;
import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.RedisOrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationStatusReconciler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real MySQL and Redis: the sweep repairs the keys the gateway reads, and never rolls a newer one back. */
class OrganizationStatusReconciliationIT extends AbstractIntegrationTest {

    @Autowired OrganizationStatusReconciler reconciler;
    @Autowired RedisOrganizationStatusStore store;
    @Autowired OrganizationRepository organizations;
    @Autowired StringRedisTemplate redis;

    private Organization persist(boolean suspended) {
        Organization organization = Organization.create("recon-" + UUID.randomUUID().toString().substring(0, 8),
                "Reconciliation org");
        if (suspended) {
            organization.suspend();
        }
        return organizations.saveAndFlush(organization);
    }

    private String status(Organization organization) {
        return redis.opsForValue().get(RedisOrganizationStatusStore.key(organization.getId()));
    }

    @Test
    void restores_the_keys_after_redis_loses_them_and_keeps_a_suspension_suspended() {
        Organization active = persist(false);
        Organization suspended = persist(true);
        redis.delete(RedisOrganizationStatusStore.key(active.getId()));
        redis.delete(RedisOrganizationStatusStore.revisionKey(active.getId()));
        redis.delete(RedisOrganizationStatusStore.key(suspended.getId()));
        redis.delete(RedisOrganizationStatusStore.revisionKey(suspended.getId()));

        reconciler.reconcile();

        assertThat(status(active)).isEqualTo("ACTIVE");
        assertThat(status(suspended)).isEqualTo("SUSPENDED");
        assertThat(redis.getExpire(RedisOrganizationStatusStore.key(active.getId()))).isEqualTo(-1L);
    }

    @Test
    void a_second_sweep_changes_nothing() {
        Organization organization = persist(false);
        reconciler.reconcile();

        assertThat(store.write(organization.getId(), "ACTIVE", organization.statusRevision()))
                .isEqualTo(WriteResult.UNCHANGED);
    }

    @Test
    void a_stale_database_read_does_not_overwrite_a_newer_suspension() {
        Organization organization = persist(false);
        long staleRevision = organization.statusRevision();
        assertThat(store.write(organization.getId(), "SUSPENDED", staleRevision + 1000))
                .isEqualTo(WriteResult.WRITTEN);

        assertThat(store.write(organization.getId(), "ACTIVE", staleRevision)).isEqualTo(WriteResult.STALE);

        assertThat(status(organization)).isEqualTo("SUSPENDED");
    }

    @Test
    void corrects_a_status_left_behind_by_a_failed_suspension() {
        Organization organization = persist(false);
        reconciler.reconcile();
        organization.suspend();
        organizations.saveAndFlush(organization);
        assertThat(status(organization)).isEqualTo("ACTIVE");

        reconciler.reconcile();

        assertThat(status(organization)).isEqualTo("SUSPENDED");
    }

    @Test
    void a_missing_revision_key_accepts_the_database_state() {
        Organization organization = persist(true);
        redis.opsForValue().set(RedisOrganizationStatusStore.key(organization.getId()), "ACTIVE");
        redis.delete(RedisOrganizationStatusStore.revisionKey(organization.getId()));

        reconciler.reconcile();

        assertThat(status(organization)).isEqualTo("SUSPENDED");
    }
}
