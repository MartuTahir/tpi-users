package ar.edu.utn.frc.tup.p4.authz;

public record Decision(boolean allowed, String reasonCode, String source, Long permissionsVersion, long cacheAgeSeconds) {
    public static Decision withoutSource(boolean allowed, String reason) {
        return new Decision(allowed, reason, "deny_no_source", null, 0);
    }
}
