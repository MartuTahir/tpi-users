package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the support-session write boundary for every private Users route. */
@Configuration(proxyBeanMethods = false)
public final class SupportReadOnlyWebConfiguration implements WebMvcConfigurer {

    /** Read-only check for requests made under a platform support session. */
    private final SupportReadOnlyInterceptor supportReadOnly;

    /** @param supportReadOnlyInterceptor global support write boundary */
    public SupportReadOnlyWebConfiguration(SupportReadOnlyInterceptor supportReadOnlyInterceptor) {
        this.supportReadOnly = supportReadOnlyInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(supportReadOnly);
    }
}
