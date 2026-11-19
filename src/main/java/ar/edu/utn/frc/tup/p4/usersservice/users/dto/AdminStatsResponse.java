package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Aggregate user counts for the global dashboard. Counts only: never people or emails.
 *
 * @param generatedAt instant the figures were computed, UTC
 * @param status {@code NO_DATA} when there are no users yet, otherwise {@code null}
 * @param users totals by role and by account state
 * @param signups accounts created per ISO week inside the requested range
 * @param activeUsers distinct users with at least one successful login in each window
 * @param twoFactorEnabledPct share of ACTIVE accounts with a confirmed authenticator app, 0-100, or {@code null}
 * @param twoFactorStatus {@code INSUFFICIENT_SAMPLE} when the rate is withheld, otherwise {@code null}
 */
// Checkstyle requires documentation for each record component, exceeding PMD's comment length cap.
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record AdminStatsResponse(
        @JsonProperty("generated_at") Instant generatedAt,
        String status,
        UserCounts users,
        List<SignupBucket> signups,
        @JsonProperty("active_users") ActiveUsers activeUsers,
        @JsonProperty("two_factor_enabled_pct") Double twoFactorEnabledPct,
        @JsonProperty("two_factor_status") String twoFactorStatus) {

    /**
     * @param total sum of {@code byStatus}, deactivated accounts included
     * @param byRole live accounts per role, every role present
     * @param byStatus accounts per ACTIVE, PENDING_ACTIVATION and DISABLED
     */
    public record UserCounts(long total,
                             @JsonProperty("by_role") Map<String, Long> byRole,
                             @JsonProperty("by_status") Map<String, Long> byStatus) { }

    /**
     * @param period ISO week such as {@code 2026-W41}
     * @param count accounts created in that week
     */
    public record SignupBucket(String period, long count) { }

    /**
     * @param last24h users active in the last 24 hours
     * @param last7d users active in the last 7 days
     * @param last30d users active in the last 30 days
     */
    public record ActiveUsers(@JsonProperty("last_24h") long last24h,
                              @JsonProperty("last_7d") long last7d,
                              @JsonProperty("last_30d") long last30d) { }
}
