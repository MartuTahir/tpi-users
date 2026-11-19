package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Supplies the authorization starter from Users' local effective-permission calculation. */
@Configuration(proxyBeanMethods = false)
@SuppressWarnings("PMD.CommentSize")
public class AuthzPermissionSourceConfiguration {

    /**
     * Avoids an HTTP call from Users back into its own permission API. The calculation is looked up on the
     * first call, not injected: the starter's advisor is created while bean post-processors are still being
     * registered, and an injected service would drag the repositories, JPA and Flyway into that phase, where
     * later post-processors (scheduling, observation, proxies) never see them.
     *
     * @param permissions provider of the same effective permission calculation used by Users endpoints
     * @return the local authorization source
     */
    @Bean
    PermissionSource usersPermissionSource(ObjectProvider<EffectivePermissionService> permissions) {
        return userId -> permissions.getObject().snapshot(userId)
                .map(snapshot -> new PermissionSnapshot(snapshot.userId(), snapshot.organizationId(),
                        snapshot.version(), snapshot.permissions()))
                .orElseThrow(UsersUnavailableException::new);
    }
}
