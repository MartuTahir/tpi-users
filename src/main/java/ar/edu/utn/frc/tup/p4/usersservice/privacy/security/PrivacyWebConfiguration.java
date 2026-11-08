package ar.edu.utn.frc.tup.p4.usersservice.privacy.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the permission interceptor on the privacy admin namespaces. */
@Configuration(proxyBeanMethods = false)
public final class PrivacyWebConfiguration implements WebMvcConfigurer {

    /** The check. */
    private final PrivacyPermissionInterceptor interceptor;

    /** Private API prefix, normally /api/users. */
    private final String privatePath;

    /**
     * @param permissionInterceptor the check
     * @param apiPath               private API prefix
     */
    public PrivacyWebConfiguration(PrivacyPermissionInterceptor permissionInterceptor,
                                   @Value("${app.api.private-path}") String apiPath) {
        this.interceptor = permissionInterceptor;
        this.privatePath = apiPath;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns(privatePath + "/admin/privacy/**",
                privatePath + "/platform/privacy/**", privatePath + "/staff/privacy/**");
    }
}
