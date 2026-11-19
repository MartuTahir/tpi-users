package ar.edu.utn.frc.tup.p4.authz;

import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;

/** Keeps JSON parsing outside the local permission source and authorization core. */
@AutoConfiguration(after = AuthzAutoConfiguration.class)
@ConditionalOnClass(JsonMapper.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AuthzJsonAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    PermissionInvalidator authzPermissionInvalidator(PermissionCache cache) { return new PermissionInvalidator(cache); }
}
