package ar.edu.utn.frc.tup.p4.authz;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.springframework.mock.web.MockHttpServletRequest;

final class TestFixtures {
    static final UUID USER = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    static final UUID OTHER_USER = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    static final UUID ORG = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final UUID OTHER_ORG = UUID.fromString("22222222-2222-4222-8222-222222222222");
    static final String PERMISSION = "course.cohort.read";
    static final String TRACE = "1234567890abcdef1234567890abcdef";
    static final String REQUEST_ID = "33333333-3333-4333-8333-333333333333";
    static final String PARENT = "00-" + TRACE + "-1234567890abcdef-01";

    static PermissionSnapshot snapshot(UUID user) { return new PermissionSnapshot(user, ORG, 17, Set.of(PERMISSION)); }
    static AuthzIdentity identity(UUID org, String... roles) {
        return new AuthzIdentity(USER, org, Set.of(roles), false, true, TRACE, REQUEST_ID, PARENT);
    }
    static MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Principal-Type", "user");
        request.addHeader("X-User-Id", USER);
        request.addHeader("X-Organization-Id", ORG);
        request.addHeader("X-User-Roles", "STUDENT, PROFESSOR");
        request.addHeader("traceparent", PARENT);
        request.addHeader("X-Request-Id", REQUEST_ID);
        return request;
    }
    static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-10-16T00:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }
}
