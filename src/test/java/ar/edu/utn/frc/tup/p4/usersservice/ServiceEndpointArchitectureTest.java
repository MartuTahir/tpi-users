package ar.edu.utn.frc.tup.p4.usersservice;

import ar.edu.utn.frc.tup.p4.authz.ServiceEndpointArchitecture;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.mockito.Mockito;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;

class ServiceEndpointArchitectureTest {
    @Test
    void service_reachable_mappings_declare_their_scopes() throws Exception {
        GenericApplicationContext context = new GenericApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("api-paths", Map.of(
                "app.api.private-path", "/api/users", "app.api.public-path", "/api/users/public")));
        context.addBeanFactoryPostProcessor(new PropertySourcesPlaceholderConfigurer());
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        for (String packageName : new String[] {
                "ar.edu.utn.frc.tup.p4.usersservice.users.controllers",
                "ar.edu.utn.frc.tup.p4.usersservice.auth.controllers",
                "ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers",
                "ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history"}) {
            for (var candidate : scanner.findCandidateComponents(packageName)) {
                Class<?> controller = Class.forName(candidate.getBeanClassName());
                context.getBeanFactory().registerSingleton("architecture_" + controller.getSimpleName(),
                        Mockito.mock(controller));
            }
        }
        context.refresh();
        RequestMappingHandlerMapping mappings = new RequestMappingHandlerMapping();
        mappings.setApplicationContext(context);
        mappings.setEmbeddedValueResolver(context.getEnvironment()::resolvePlaceholders);
        mappings.afterPropertiesSet();
        context.getBeanFactory().registerSingleton("requestMappingHandlerMapping", mappings);

        assertThatCode(() -> ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of()))
                .doesNotThrowAnyException();
        context.close();
    }
}
