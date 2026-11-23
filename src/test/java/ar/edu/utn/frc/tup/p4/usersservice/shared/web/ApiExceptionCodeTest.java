package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins, factory by factory, the {@code type} the front already maps and the
 * {@code code} of the issue #159 catalog. The expectations are written by hand
 * from the catalog on purpose: deriving them from the code would prove nothing.
 */
class ApiExceptionCodeTest {

    private static final String VALIDATION = "validation";

    private record Case(ApiException error, String slug, UsersErrorCode code, int status) { }

    @SuppressWarnings("deprecation")
    private static List<Case> cases() {
        return List.of(
                new Case(ApiException.validation("x"), "validation", UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.whitelistRequestExpired(), "whitelist-request-expired",
                        UsersErrorCode.USERS_WHITELIST_REQUEST_EXPIRED, 400),
                new Case(ApiException.invalidCredentials(), "invalid-credentials",
                        UsersErrorCode.USERS_INVALID_CREDENTIALS, 401),
                new Case(ApiException.sessionClosed(), "session-closed", UsersErrorCode.USERS_SESSION_CLOSED, 401),
                new Case(ApiException.sessionSuperseded(), "session-superseded",
                        UsersErrorCode.USERS_SESSION_SUPERSEDED, 401),
                new Case(ApiException.routeNotFound(), "route-not-found", UsersErrorCode.ROUTE_NOT_FOUND, 404),
                new Case(ApiException.invalidLink(), "invalid-link", UsersErrorCode.USERS_INVALID_LINK, 400),
                new Case(ApiException.invalidCode(), "invalid-code", UsersErrorCode.USERS_INVALID_CODE, 400),
                new Case(ApiException.pendingAccount(AccountStatus.PENDING_COURSE), "pending-account",
                        UsersErrorCode.USERS_PENDING_ACCOUNT, 403),
                new Case(ApiException.accountSuspended(), "account-suspended",
                        UsersErrorCode.USERS_ACCOUNT_SUSPENDED, 403),
                new Case(ApiException.forAccountStatus(AccountStatus.SUSPENDED), "account-suspended",
                        UsersErrorCode.USERS_ACCOUNT_SUSPENDED, 403),
                new Case(ApiException.passwordChangeRequired(), "password-change-required",
                        UsersErrorCode.USERS_PASSWORD_CHANGE_REQUIRED, 403),
                new Case(ApiException.onboardingPending(), "onboarding-pending",
                        UsersErrorCode.USERS_ONBOARDING_PENDING, 403),
                new Case(ApiException.emailNotWhitelisted("x"), "email-not-whitelisted",
                        UsersErrorCode.USERS_EMAIL_NOT_WHITELISTED, 403),
                new Case(ApiException.endpointRemoved(), "endpoint-removed",
                        UsersErrorCode.USERS_ENDPOINT_REMOVED, 410),
                new Case(ApiException.accessDenied(), "access-denied", UsersErrorCode.FORBIDDEN, 403),
                new Case(ApiException.organizationRequired(), "organization-required",
                        UsersErrorCode.ORGANIZATION_REQUIRED, 403),
                new Case(ApiException.conflict("x"), "conflict", UsersErrorCode.CONFLICT, 409),
                new Case(ApiException.lastAdmin(), "last-admin", UsersErrorCode.USERS_LAST_ADMIN, 409),
                new Case(ApiException.permissionEscalation(), "permission-escalation",
                        UsersErrorCode.USERS_PERMISSION_ESCALATION, 403),
                new Case(ApiException.unknownPermission(), "unknown-permission",
                        UsersErrorCode.USERS_UNKNOWN_PERMISSION, 422),
                new Case(ApiException.unknownBasePackPermission(), "unknown-permission",
                        UsersErrorCode.USERS_UNKNOWN_PERMISSION, 400),
                new Case(ApiException.permissionWrongScope(), "permission-wrong-scope",
                        UsersErrorCode.USERS_PERMISSION_WRONG_SCOPE, 422),
                new Case(ApiException.lastOrgAdmin(), "last-org-admin", UsersErrorCode.USERS_LAST_ORG_ADMIN, 409),
                new Case(ApiException.permissionConflict(), "permission-conflict",
                        UsersErrorCode.USERS_PERMISSION_CONFLICT, 409),
                new Case(ApiException.permissionPackNameTaken(), "permission-pack-name-taken",
                        UsersErrorCode.USERS_PERMISSION_PACK_NAME_TAKEN, 409),
                new Case(ApiException.organizationNameTaken(), "organization-name-taken",
                        UsersErrorCode.USERS_ORGANIZATION_NAME_TAKEN, 409),
                new Case(ApiException.organizationSlugTaken(), "organization-slug-taken",
                        UsersErrorCode.USERS_ORGANIZATION_SLUG_TAKEN, 409),
                new Case(ApiException.duplicateEmail(), "duplicate-email", UsersErrorCode.USERS_DUPLICATE_EMAIL, 409),
                new Case(ApiException.alreadyRegistered(), "already-registered",
                        UsersErrorCode.USERS_ALREADY_REGISTERED, 409),
                new Case(ApiException.alreadyRegisteredAsOtherRole("PROFESSOR"), "already-registered-other-role",
                        UsersErrorCode.USERS_ALREADY_REGISTERED_OTHER_ROLE, 409),
                new Case(ApiException.duplicateLegajo(), "duplicate-legajo",
                        UsersErrorCode.USERS_DUPLICATE_LEGAJO, 409),
                new Case(ApiException.tooManyAttempts(Duration.ofSeconds(5)), "too-many-attempts",
                        UsersErrorCode.USERS_TOO_MANY_ATTEMPTS, 429),
                new Case(ApiException.providerNotSupported(), "provider-not-supported",
                        UsersErrorCode.USERS_PROVIDER_NOT_SUPPORTED, 400),
                new Case(ApiException.invalidLinkState(), "invalid-link-state",
                        UsersErrorCode.USERS_INVALID_LINK_STATE, 400),
                new Case(ApiException.linkUserMismatch(), "link-user-mismatch",
                        UsersErrorCode.USERS_LINK_USER_MISMATCH, 409),
                new Case(ApiException.providerAlreadyLinked(GitProvider.GITHUB), "provider-already-linked",
                        UsersErrorCode.USERS_PROVIDER_ALREADY_LINKED, 409),
                new Case(ApiException.providerAccountTaken(GitProvider.GITHUB), "provider-account-taken",
                        UsersErrorCode.USERS_PROVIDER_ACCOUNT_TAKEN, 409),
                new Case(ApiException.emailMismatch(GitProvider.GITHUB, "u", "a@b.c", "d@e.f"),
                        "github-email-mismatch", UsersErrorCode.USERS_GITHUB_EMAIL_MISMATCH, 409),
                new Case(ApiException.trustedDeviceNotFound(), "trusted-device-not-found",
                        UsersErrorCode.USERS_TRUSTED_DEVICE_NOT_FOUND, 404),
                new Case(ApiException.providerNotLinked(), "provider-not-linked",
                        UsersErrorCode.USERS_PROVIDER_NOT_LINKED, 404),
                new Case(ApiException.providerUnavailable(GitProvider.GITHUB), "provider-unavailable",
                        UsersErrorCode.BAD_GATEWAY, 502),
                new Case(ApiException.providerInvalidIdentity(), "provider-invalid-identity",
                        UsersErrorCode.USERS_PROVIDER_INVALID_IDENTITY, 502),
                new Case(ApiException.githubEmailUnavailable(), "github-email-unavailable",
                        UsersErrorCode.USERS_GITHUB_EMAIL_UNAVAILABLE, 502),
                new Case(ApiException.githubEmailPermissionRequired(), "github-email-permission-required",
                        UsersErrorCode.USERS_GITHUB_EMAIL_PERMISSION_REQUIRED, 502),
                new Case(ApiException.invalidAvatar("x"), "invalid-avatar",
                        UsersErrorCode.USERS_INVALID_AVATAR, 400),
                new Case(ApiException.avatarNotUploaded(), "avatar-not-uploaded",
                        UsersErrorCode.USERS_AVATAR_NOT_UPLOADED, 400),
                new Case(ApiException.avatarConflict(), "avatar-conflict", UsersErrorCode.USERS_AVATAR_CONFLICT, 409),
                new Case(ApiException.settingChangeConflict(), "conflict", UsersErrorCode.CONFLICT, 409),
                new Case(ApiException.invalidBanner("x"), "invalid-banner",
                        UsersErrorCode.USERS_INVALID_BANNER, 400),
                new Case(ApiException.bannerNotUploaded(), "banner-not-uploaded",
                        UsersErrorCode.USERS_BANNER_NOT_UPLOADED, 404),
                new Case(ApiException.bannerConflict(), "banner-conflict", UsersErrorCode.USERS_BANNER_CONFLICT, 409),
                new Case(ApiException.invalidLogo("x"), "invalid-logo", UsersErrorCode.USERS_INVALID_LOGO, 400),
                new Case(ApiException.logoNotUploaded(), "logo-not-uploaded",
                        UsersErrorCode.USERS_LOGO_NOT_UPLOADED, 400),
                new Case(ApiException.storageUnavailable(), "storage-unavailable",
                        UsersErrorCode.SERVICE_UNAVAILABLE, 503),
                new Case(ApiException.backofficeUnavailable(), "service-unavailable",
                        UsersErrorCode.SERVICE_UNAVAILABLE, 503),
                new Case(ApiException.invalidAsset("x"), "invalid-asset", UsersErrorCode.USERS_INVALID_ASSET, 400),
                new Case(ApiException.assetNotUploaded(), "asset-not-uploaded",
                        UsersErrorCode.USERS_ASSET_NOT_UPLOADED, 400),
                new Case(ApiException.userNotFound(), "user-not-found", UsersErrorCode.USERS_USER_NOT_FOUND, 404),
                new Case(ApiException.assetNotFound(), "asset-not-found", UsersErrorCode.USERS_ASSET_NOT_FOUND, 404),
                new Case(ApiException.assetBusy(Duration.ofSeconds(1)), "asset-busy",
                        UsersErrorCode.USERS_ASSET_BUSY, 429),
                new Case(ApiException.storageQuotaExceeded(), "storage-quota-exceeded",
                        UsersErrorCode.USERS_STORAGE_QUOTA_EXCEEDED, 507),
                new Case(ApiException.invalidInvitation(), "invalid-invitation",
                        UsersErrorCode.USERS_INVALID_INVITATION, 404),
                new Case(ApiException.invitationLocked(), "invitation-locked",
                        UsersErrorCode.USERS_INVITATION_LOCKED, 409),
                new Case(ApiException.invitationNoLongerValid(), "invitation-no-longer-valid",
                        UsersErrorCode.USERS_INVITATION_NO_LONGER_VALID, 409),
                new Case(ApiException.courseUnavailable(), "course-unavailable",
                        UsersErrorCode.SERVICE_UNAVAILABLE, 503),
                new Case(ApiException.notesUnavailable(), "notes-unavailable",
                        UsersErrorCode.USERS_NOTES_UNAVAILABLE, 503),
                new Case(ApiException.secondaryEmailTaken(), "secondary-email-taken",
                        UsersErrorCode.USERS_SECONDARY_EMAIL_TAKEN, 409),
                new Case(ApiException.institutionalEmail(), "institutional-email",
                        UsersErrorCode.USERS_INSTITUTIONAL_EMAIL, 400),
                new Case(ApiException.sameAsMainEmail(), "same-as-main-email",
                        UsersErrorCode.USERS_SAME_AS_MAIN_EMAIL, 400),
                new Case(ApiException.secondaryAlreadyVerified(), "secondary-already-verified",
                        UsersErrorCode.USERS_SECONDARY_ALREADY_VERIFIED, 409),
                new Case(ApiException.secondaryNotFound(), "secondary-not-found",
                        UsersErrorCode.USERS_SECONDARY_NOT_FOUND, 404),
                new Case(ApiException.pendingMismatch(), "pending-mismatch",
                        UsersErrorCode.USERS_PENDING_MISMATCH, 400),
                new Case(ApiException.secondaryNotVerified(), "secondary-not-verified",
                        UsersErrorCode.USERS_SECONDARY_NOT_VERIFIED, 409),
                new Case(ApiException.totpAlreadyActive(), "totp-already-active",
                        UsersErrorCode.USERS_TOTP_ALREADY_ACTIVE, 409),
                new Case(ApiException.totpNotActive(), "totp-not-active", UsersErrorCode.USERS_TOTP_NOT_ACTIVE, 409),
                new Case(ApiException.totpSetupConflict(), "totp-setup-conflict",
                        UsersErrorCode.USERS_TOTP_SETUP_CONFLICT, 409),
                new Case(ApiException.invalidPassword(), "invalid-password",
                        UsersErrorCode.USERS_INVALID_PASSWORD, 400),
                new Case(ApiException.agentTokenInvalid(), "agent-token-invalid",
                        UsersErrorCode.USERS_AGENT_TOKEN_INVALID, 401),
                new Case(ApiException.agentAccountIneligible(), "agent-account-ineligible",
                        UsersErrorCode.USERS_AGENT_ACCOUNT_INELIGIBLE, 403),
                new Case(ApiException.totpSetupRequired(), "totp-setup-required",
                        UsersErrorCode.USERS_TOTP_SETUP_REQUIRED, 409),
                new Case(ApiException.replacementRequired(), "replacement-required",
                        UsersErrorCode.USERS_REPLACEMENT_REQUIRED, 409),
                new Case(ApiException.googleUnlinkRequired(), "google-unlink-required",
                        UsersErrorCode.USERS_GOOGLE_UNLINK_REQUIRED, 409),
                new Case(ApiException.googleAlreadyLinked(), "google-already-linked",
                        UsersErrorCode.USERS_GOOGLE_ALREADY_LINKED, 409),
                new Case(ApiException.googleSubjectTaken(), "google-subject-taken",
                        UsersErrorCode.USERS_GOOGLE_SUBJECT_TAKEN, 409),
                new Case(ApiException.invalidGoogleCredential(), "invalid-google-credential",
                        UsersErrorCode.USERS_INVALID_GOOGLE_CREDENTIAL, 400),
                new Case(ApiException.googleNotLinked(), "google-not-linked",
                        UsersErrorCode.USERS_GOOGLE_NOT_LINKED, 401),
                new Case(ApiException.googleLinkNotFound(), "google-not-linked",
                        UsersErrorCode.USERS_GOOGLE_NOT_LINKED, 404),
                new Case(ApiException.googleEmailUnusable(), "google-email-unusable",
                        UsersErrorCode.USERS_GOOGLE_EMAIL_UNUSABLE, 409),
                new Case(ApiException.googleUnavailable(), "google-unavailable",
                        UsersErrorCode.SERVICE_UNAVAILABLE, 503),
                new Case(ApiException.termsCooldownNotElapsed(Instant.EPOCH), "terms-cooldown-not-elapsed",
                        UsersErrorCode.USERS_TERMS_COOLDOWN_NOT_ELAPSED, 409),
                new Case(ApiException.termsVersionAlreadyScheduled(), "terms-version-already-scheduled",
                        UsersErrorCode.USERS_TERMS_VERSION_ALREADY_SCHEDULED, 409),
                new Case(ApiException.termsVersionNotDeletable(), "terms-version-not-deletable",
                        UsersErrorCode.USERS_TERMS_VERSION_NOT_DELETABLE, 409),
                new Case(ApiException.termsPending(), "terms-pending", UsersErrorCode.USERS_TERMS_PENDING, 403),
                new Case(ApiException.termsVersionNotFound(), "terms-version-not-found",
                        UsersErrorCode.USERS_TERMS_VERSION_NOT_FOUND, 404),
                new Case(ApiException.termsVersionNotDraft(), "terms-version-not-draft",
                        UsersErrorCode.USERS_TERMS_VERSION_NOT_DRAFT, 409),
                new Case(ApiException.termsVersionNotScheduled(), "terms-version-not-scheduled",
                        UsersErrorCode.USERS_TERMS_VERSION_NOT_SCHEDULED, 409),
                new Case(ApiException.termsVersionCodeRegressive("v1.0.0"), "terms-version-code-regressive",
                        UsersErrorCode.USERS_TERMS_VERSION_CODE_REGRESSIVE, 409),
                new Case(ApiException.termsVersionNotAcceptable(), "terms-version-not-acceptable",
                        UsersErrorCode.USERS_TERMS_VERSION_NOT_ACCEPTABLE, 409));
    }

    // The input-rule and business-rule factories added with the per-field errors[] (PR B).
    private static List<Case> ruleCases() {
        MediaRejection rejection = MediaRejection.sizeOutOfRange(1);
        return List.of(
                new Case(ApiException.validation("x", "f", UsersErrorCode.VALIDATION_REQUIRED, Map.of()),
                        VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.required("x", "f"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.tooShort("x", "f", 1, "characters"), VALIDATION,
                        UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.tooLong("x", "f", 1, "bytes"), VALIDATION,
                        UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.outOfRange("x", "f", 1, 2), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.belowMinimum("x", "f", 1), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.invalidFormat("x", "f"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.invalidFormat("x"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.invalidValue("x", "f"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.invalidValue("x", "f", List.of("a")), VALIDATION,
                        UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.containsHtml("x", "f"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.passwordTooCommon("x"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.passwordMismatch("x"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.passwordSameAsCurrent("x"), VALIDATION, UsersErrorCode.VALIDATION_ERROR, 400),
                new Case(ApiException.termsVersionOutdated("x", "v1"), VALIDATION,
                        UsersErrorCode.USERS_TERMS_VERSION_OUTDATED, 400),
                new Case(ApiException.cannotDeactivateSelf("x", "ADMIN"), VALIDATION,
                        UsersErrorCode.USERS_CANNOT_DEACTIVATE_SELF, 400),
                new Case(ApiException.cannotChangeOwnRole("x", "GESTOR"), VALIDATION,
                        UsersErrorCode.USERS_CANNOT_CHANGE_OWN_ROLE, 400),
                new Case(ApiException.cannotCloseCurrentSession("x"), VALIDATION,
                        UsersErrorCode.USERS_CANNOT_CLOSE_CURRENT_SESSION, 400),
                new Case(ApiException.onboardingTourIncomplete("x"), VALIDATION,
                        UsersErrorCode.USERS_ONBOARDING_TOUR_INCOMPLETE, 400),
                new Case(ApiException.emailAlreadyWhitelisted("x"), VALIDATION,
                        UsersErrorCode.USERS_EMAIL_ALREADY_WHITELISTED, 400),
                new Case(ApiException.emailWhitelistedUnderOtherRole("x"), VALIDATION,
                        UsersErrorCode.USERS_EMAIL_WHITELISTED_UNDER_OTHER_ROLE, 400),
                new Case(ApiException.whitelistRequestAlreadyResolved("x"), VALIDATION,
                        UsersErrorCode.USERS_WHITELIST_REQUEST_ALREADY_RESOLVED, 400),
                new Case(ApiException.emailNotWhitelisted("x", List.of("a.b")), "email-not-whitelisted",
                        UsersErrorCode.USERS_EMAIL_NOT_WHITELISTED, 403),
                new Case(ApiException.invalidAvatar("x", rejection), "invalid-avatar",
                        UsersErrorCode.USERS_INVALID_AVATAR, 400),
                new Case(ApiException.invalidBanner("x", rejection), "invalid-banner",
                        UsersErrorCode.USERS_INVALID_BANNER, 400),
                new Case(ApiException.invalidLogo("x", rejection), "invalid-logo",
                        UsersErrorCode.USERS_INVALID_LOGO, 400),
                new Case(ApiException.invalidAsset("x", rejection), "invalid-asset",
                        UsersErrorCode.USERS_INVALID_ASSET, 400));
    }

    private static List<Case> allCases() {
        List<Case> all = new ArrayList<>(cases());
        all.addAll(ruleCases());
        return all;
    }

    @Test
    void every_factory_keeps_its_public_type_and_status_and_has_the_catalog_code() {
        for (Case c : allCases()) {
            assertThat(c.error().getType().toString())
                    .as("type of %s", c.code())
                    .isEqualTo("https://tpi.utn.frc/errors/" + c.slug());
            assertThat(c.error().getCode()).as("code of %s", c.slug()).isEqualTo(c.code());
            assertThat(c.error().getStatus().value()).as("status of %s", c.slug()).isEqualTo(c.status());
        }
    }

    @Test
    void the_table_covers_every_public_factory() {
        long factories = Arrays.stream(ApiException.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()) && Modifier.isStatic(m.getModifiers()))
                .filter(m -> m.getReturnType() == ApiException.class)
                .count();

        // googleNotLinked and googleLinkNotFound are two factories of the same code, and so are unknownPermission
        // and unknownBasePackPermission; every other row is one.
        assertThat((long) allCases().size()).isEqualTo(factories);
    }

    @Test
    void the_status_a_code_is_normally_answered_with_matches_its_factories_except_the_two_google_ones() {
        for (Case c : allCases()) {
            if (c.code() == UsersErrorCode.USERS_GOOGLE_NOT_LINKED && c.status() == 404) {
                continue;
            }
            // A base pack edit names the code in its path, so an unknown one is a malformed request there.
            if (c.code() == UsersErrorCode.USERS_UNKNOWN_PERMISSION && c.status() == 400) {
                continue;
            }
            assertThat(c.code().defaultStatus().value()).as("default status of %s", c.code()).isEqualTo(c.status());
        }
    }
}
