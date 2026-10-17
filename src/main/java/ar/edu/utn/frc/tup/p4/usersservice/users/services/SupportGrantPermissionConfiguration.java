package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Provides a deny-all permission adapter by default. */
@Configuration
public class SupportGrantPermissionConfiguration {

    /**
     * Denies access when no permissions adapter has been installed.
     *
     * @return closed permission adapter for deployments without the permissions front
     */
    @Bean
    @ConditionalOnMissingBean(SupportGrantPermissionChecker.class)
    public SupportGrantPermissionChecker closedSupportGrantPermissions() {
        return new SupportGrantPermissionChecker() {
            @Override
            public void requireManage(java.util.UUID platformActorId) {
                throw ApiException.accessDenied();
            }

            @Override
            public void requireUse(java.util.UUID platformActorId, java.util.UUID organizationId) {
                throw ApiException.accessDenied();
            }
        };
    }
}
