package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/** Configures stateless security for requests validated by the gateway. */
@Configuration
@EnableMethodSecurity          // enables @PreAuthorize (layer 1)
public class SecurityConfig {

    /**
     * Creates the password encoder required by DEC-38.
     *
     * @param strength configured BCrypt work factor
     * @return BCrypt password encoder
     */
    @Bean
    PasswordEncoder passwordEncoder(
            @Value("${users.security.bcrypt-strength:12}") int strength) {
        return new BCryptPasswordEncoder(strength);
    }

    /**
     * Builds the stateless filter chain; overrides must preserve gateway identity.
     * @param http security configuration builder
     * @param identityFilter trusted gateway identity filter
     * @param publicPath public API path prefix
     * @return configured security filter chain
     * @throws Exception when Spring cannot build the filter chain
     */
    // HttpSecurity.build() declares throws Exception; the signature is not ours.
    // Recovery mode starts without a web server, where HttpSecurity does not exist.
    // The password encoder above stays available for that run.
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain chain(HttpSecurity http, GatewayIdentityFilter identityFilter,
            @Value("${app.api.public-path}") String publicPath) throws Exception {
        return http
                // No CSRF and no session: a stateless API behind the gateway.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .addFilterBefore(identityFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers(publicPath + "/**").permitAll()
                        .requestMatchers("/.well-known/**").permitAll()
                        .requestMatchers("/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/prometheus").permitAll()
                        // The dispatch to /error runs WITHOUT the GatewayIdentityFilter
                        // (OncePerRequestFilter skips the ERROR dispatch): if it
                        // required authentication, any internal error would come
                        // out as a 401 and the frontend would send the user to
                        // the login screen because of a 404.
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                // Without this Spring falls back to Http403ForbiddenEntryPoint and a
                // request WITHOUT identity gets a 403 rather than a 401 — which
                // is what DoD criterion #16 asks for. They mean different things
                // to a client: 403 is "we know who you are and you cannot", 401
                // is "we do not know who you are". And the body has to be the
                // uniform ProblemDetail, not the default error page.
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(entryPoint())
                        // And the 403 for the same reason: the AccessDeniedException raised
                        // by @PreAuthorize is handled by the ExceptionTranslationFilter,
                        // NOT by the @RestControllerAdvice, so without this the
                        // default Spring body comes out — a correct 403 with no
                        // `type`, on the most frequent error of all: the role
                        // one. The contract says `access-denied`.
                        .accessDeniedHandler(accessDenied()))
                // DEC-08: there is NO .oauth2ResourceServer(...). If somebody adds it,
                // UsersServiceApplicationTest fails on the JwtDecoder in the context.
                .build();
    }

    /**
     * Creates the uniform access-denied handler used for HTTP 403 responses.
     *
     * @return access-denied handler
     */
    private AccessDeniedHandler accessDenied() {
        return (request, response, ex) -> {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/problem+json");
            response.getWriter().write(
                    "{\"type\":\"" + ErrorTypes.ACCESS_DENIED + "\","
                    + "\"title\":\"Access denied\","
                    + "\"status\":403,"
                    + "\"detail\":\"You do not have permission for this operation.\","
                    + "\"instance\":\"" + request.getRequestURI() + "\"}");
        };
    }

    /**
     * Creates the uniform authentication entry point used for HTTP 401 responses.
     *
     * @return authentication entry point
     */
    private AuthenticationEntryPoint entryPoint() {
        return (request, response, ex) -> {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/problem+json");
            response.getWriter().write(
                    "{\"type\":\"" + ErrorTypes.NOT_AUTHENTICATED + "\","
                    + "\"title\":\"Not authenticated\","
                    + "\"status\":401,"
                    + "\"detail\":\"The request does not contain validated identity headers.\","
                    + "\"instance\":\"" + request.getRequestURI() + "\"}");
        };
    }
}
