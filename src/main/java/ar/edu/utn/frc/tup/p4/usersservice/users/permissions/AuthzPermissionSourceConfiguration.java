package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Supplies the authorization starter from Users' local effective-permission calculation. */
@Configuration(proxyBeanMethods = false)
@SuppressWarnings("PMD.CommentSize")
public class AuthzPermissionSourceConfiguration {

    /**
     * Avoids an HTTP call from Users back into its own permission API.
     *
     * @param permissions the same effective permission calculation used by Users endpoints
     * @return the local authorization source
     */
    @Bean
    PermissionSource usersPermissionSource(EffectivePermissionService permissions) {
        return userId -> permissions.snapshot(userId)
                .map(snapshot -> new PermissionSnapshot(snapshot.userId(), snapshot.organizationId(),
                        snapshot.version(), snapshot.permissions()))
                .orElseThrow(UsersUnavailableException::new);
    }
}
