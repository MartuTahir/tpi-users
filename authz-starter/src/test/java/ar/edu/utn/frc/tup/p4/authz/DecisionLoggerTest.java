package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class DecisionLoggerTest {
    final Logger logger = (Logger) LoggerFactory.getLogger(DecisionLogger.class);
    final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    final AuthzProperties properties = new AuthzProperties();

    @BeforeEach void capture() { appender.start(); logger.addAppender(appender); }
    @AfterEach void cleanup() { logger.detachAppender(appender); appender.stop(); RequestContextHolder.resetRequestAttributes(); }

    @Test void logsExactlyOneDecisionWithEveryContractFieldAndNoPersonalData() {
        properties.setMode(AuthzProperties.Mode.ON);
        var request = request();
        request.addHeader("Authorization", "Bearer sensitive-token");
        request.addHeader("Cookie", "fu_at=sensitive-cookie");
        request.addHeader("X-User-Email", "private@example.test");
        request.addHeader("X-User-Name", "Private Name");
        request.setRemoteAddr("192.0.2.5");
        request.setContent("sensitive-body".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var cache = new PermissionCache(TestFixtures::snapshot, new MutableClock(), properties.getCache());
        var evaluator = new PermissionEvaluator(properties, cache, LegacyAuthorization.headerRoles(), new DecisionLogger());
        evaluator.require(AuthzIdentity.current(properties.getHeaders()), PERMISSION, new String[]{});
        assertThat(appender.list).hasSize(1);
        var event = appender.list.getFirst();
        assertThat(event.getMessage()).isEqualTo("authz.decision");
        var fields = fields(event);
        assertThat(fields.keySet()).containsExactlyInAnyOrder("trace_id", "request_id", "user_id", "organization_id", "permission",
                "decision", "reason_code", "mode", "source", "permissions_version", "cache_age_s");
        assertThat(fields).containsEntry("trace_id", TRACE).containsEntry("request_id", REQUEST_ID)
                .containsEntry("user_id", USER).containsEntry("organization_id", ORG)
                .containsEntry("permission", PERMISSION).containsEntry("decision", "allow")
                .containsEntry("reason_code", "permission_granted").containsEntry("mode", "on")
                .containsEntry("source", "users").containsEntry("permissions_version", 17L).containsEntry("cache_age_s", 0L);
        assertThat(fields.toString() + event.getFormattedMessage()).doesNotContain("sensitive", "private@example.test", "Private Name", "192.0.2.5", "Authorization", "Cookie");
        assertThat(event.getThrowableProxy()).isNull();
    }
    @Test void shadowDiffIsOnlyEmittedForDifferencesAndIncludesBothDecisions() {
        var writer = new DecisionLogger();
        var denied = Decision.withoutSource(false, "missing_permission");
        writer.shadowDiff(identity(ORG), PERMISSION, denied, false);
        assertThat(appender.list).isEmpty();
        writer.shadowDiff(identity(ORG), PERMISSION, denied, true);
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.getFirst().getMessage()).isEqualTo("authz.shadow.diff");
        assertThat(fields(appender.list.getFirst())).containsEntry("role_decision", "allow").containsEntry("permission_decision", "deny");
    }
    @Test void organizationDenialDoesNotLogResourceOrganization() {
        var guard = new ResourceOrgGuard(properties, SupportAccessChecker.denyAll(), new DecisionLogger());
        assertThatThrownBy(() -> guard.require(identity(ORG), OTHER_ORG)).isInstanceOf(ResourceNotFoundException.class);
        assertThat(appender.list).hasSize(1);
        var fields = fields(appender.list.getFirst());
        assertThat(fields).containsEntry("reason_code", "organization_mismatch").containsEntry("organization_id", ORG);
        assertThat(fields.toString()).doesNotContain(OTHER_ORG.toString());
    }
    @Test void invalidCorrelationHeadersAreOmittedInsteadOfLogged() {
        var request = request();
        request.removeHeader("X-Request-Id");
        request.addHeader("X-Request-Id", "private@example.test");
        request.removeHeader("traceparent");
        request.addHeader("traceparent", "00-00000000000000000000000000000000-0000000000000000-01");
        var identity = AuthzIdentity.from(request, properties.getHeaders());
        assertThat(identity.requestId()).isNull();
        assertThat(identity.traceparent()).isNull();
        assertThat(identity.traceId()).isNull();
    }
    private static Map<String, Object> fields(ILoggingEvent event) {
        return event.getKeyValuePairs().stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value == null ? "<null>" : pair.value));
    }
}
