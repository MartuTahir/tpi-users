package ar.edu.utn.frc.tup.p4.usersservice.config;

import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.AccountGateInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC configuration: applies the account gates to private routes.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    /** Interceptor that enforces the account gates. */
    private final AccountGateInterceptor gates;

    /** Prefix of the public API routes. */
    private final String publicPath;

    /** Prefix of the private API routes. */
    private final String privatePath;

    /**
     * Creates the configuration.
     *
     * @param gateInterceptor the account gate interceptor
     * @param publicApiPath the prefix of the public API routes
     * @param privateApiPath the prefix of the private API routes
     */
    public WebConfig(AccountGateInterceptor gateInterceptor,
            @Value("${app.api.public-path}") String publicApiPath,
            @Value("${app.api.private-path}") String privateApiPath) {
        this.gates = gateInterceptor;
        this.publicPath = publicApiPath;
        this.privatePath = privateApiPath;
    }

    /**
     * Registers the account gates on private routes only.
     *
     * @param registry the interceptor registry
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(gates)
                .addPathPatterns(privatePath + "/**")
                .excludePathPatterns(publicPath + "/**");   // Public routes have no gates.
    }
}
