package ar.edu.utn.frc.tup.p4.authz;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import java.util.Locale;

/** A fixed allowlist of fields; no input request, authentication object or exception is logged. */
public class DecisionLogger {
    private static final Logger LOG = LoggerFactory.getLogger(DecisionLogger.class);

    public void decision(AuthzIdentity identity, String permission, AuthzProperties.Mode mode, Decision decision) {
        fields(identity, permission, mode, decision).log("authz.decision");
    }

    public void shadowDiff(AuthzIdentity identity, String permission, Decision permissionDecision, boolean roleAllowed) {
        if (permissionDecision.allowed() != roleAllowed) {
            fields(identity, permission, AuthzProperties.Mode.SHADOW, permissionDecision)
                    .addKeyValue("role_decision", roleAllowed ? "allow" : "deny")
                    .addKeyValue("permission_decision", permissionDecision.allowed() ? "allow" : "deny")
                    .log("authz.shadow.diff");
        }
    }

    private LoggingEventBuilder fields(AuthzIdentity identity, String permission, AuthzProperties.Mode mode, Decision result) {
        return LOG.atInfo()
                .addKeyValue("trace_id", identity.traceId())
                .addKeyValue("request_id", identity.requestId())
                .addKeyValue("user_id", identity.userId())
                .addKeyValue("organization_id", identity.organizationId())
                .addKeyValue("permission", permission)
                .addKeyValue("decision", result.allowed() ? "allow" : "deny")
                .addKeyValue("reason_code", result.reasonCode())
                .addKeyValue("mode", mode.name().toLowerCase(Locale.ROOT))
                .addKeyValue("source", result.source())
                .addKeyValue("permissions_version", result.permissionsVersion())
                .addKeyValue("cache_age_s", result.cacheAgeSeconds());
    }
}
