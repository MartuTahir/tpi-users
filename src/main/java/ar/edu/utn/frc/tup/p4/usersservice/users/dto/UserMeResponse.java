package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Mascot;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record UserMeResponse(String id,
                             @JsonProperty("first_names") String firstNames,
                             @JsonProperty("last_names") String lastNames,
                             String legajo, String email, Role role,
                             @JsonProperty("account_status") AccountStatus accountStatus,
                             @JsonProperty("must_change_password") boolean mustChangePassword,
                             @JsonProperty("first_login") boolean firstLogin,
                             @JsonProperty("guided_tour_completed") boolean guidedTourCompleted,
                             @JsonProperty("github_username") String githubUsername,
                             @JsonProperty("avatar_ref") String avatarRef,
                             @JsonProperty("avatar_url") String avatarUrl,
                             @JsonProperty("banner_ref") String bannerRef,
                             @JsonProperty("banner_url") String bannerUrl,
                             @JsonProperty("email_verified") boolean emailVerified,
                             @JsonProperty("created_at") Instant createdAt,
                             @JsonProperty("terms_accepted_at") Instant termsAcceptedAt,
                             @JsonProperty("terms_version") String termsVersion,
                             @JsonProperty("password_changed_at") Instant passwordChangedAt,
                             @JsonProperty("secondary_email") String secondaryEmail,
                             @JsonProperty("secondary_email_verified") boolean secondaryEmailVerified,
                             @JsonProperty("google_linked") boolean googleLinked,
                             @JsonProperty("google_email") String googleEmail,
                             @JsonProperty("organization_id") String organizationId,
                             @JsonProperty("organization_slug") String organizationSlug,
                             @JsonProperty("current_terms_version") String currentTermsVersion,
                             @JsonProperty("current_terms_enforcement_date") Instant currentTermsEnforcementDate,
                             @JsonProperty("terms_reacceptance_required") boolean termsReacceptanceRequired,
                             @JsonProperty("newer_terms_available") boolean newerTermsAvailable,
                             @JsonProperty("pre_accepted_terms_version") String preAcceptedTermsVersion,
                             @JsonProperty("cancelled_terms_version") String cancelledTermsVersion,
                             @JsonProperty("terms_last_seen_version") String termsLastSeenVersion,
                             @JsonProperty("scheduled_terms_version") String scheduledTermsVersion,
                             @JsonProperty("scheduled_terms_revision") String scheduledTermsRevision,
                             @JsonProperty("git_link_required") boolean gitLinkRequired,
                             @JsonProperty("mascot") Mascot mascot) { }
