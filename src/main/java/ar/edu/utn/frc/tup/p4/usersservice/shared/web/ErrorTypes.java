package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import java.net.URI;

/** The same prefix the gateway uses: a single namespace for errors. */
public final class ErrorTypes {
    /** Common namespace for all problem type identifiers. */
    private static final String BASE = "https://tpi.utn.frc/errors/";

    /** Request validation failed. */
    public static final URI VALIDATION               = URI.create(BASE + "validation");
    /** Ephemeral Notes storage could not be used safely. */
    public static final URI NOTES_UNAVAILABLE = URI.create(BASE + "notes-unavailable");
    /** Request Content-Type is not supported by the endpoint. */
    public static final URI UNSUPPORTED_MEDIA_TYPE   = URI.create(BASE + "unsupported-media-type");
    /** A whitelist request has passed its authoritative deadline. */
    public static final URI WHITELIST_REQUEST_EXPIRED = URI.create(BASE + "whitelist-request-expired");
    /**
     * The SAME type the gateway uses for a request with no valid identity.
     * Here it applies when a request arrives WITHOUT the X-* headers: it should
     * not happen in production (the gateway cuts first), but if it does the
     * response has to be identical no matter where it came from.
     */
    public static final URI NOT_AUTHENTICATED           = URI.create(BASE + "not-authenticated");
    /** Supplied credentials do not identify a valid account. */
    public static final URI INVALID_CREDENTIALS   = URI.create(BASE + "invalid-credentials");
    /**
     * The SAME two types the gateway uses when the token's session id is not
     * the current one. Here the refresh emits them: a refresh token that no
     * longer works is not a wrong credential, it is a session that stopped
     * existing, and the message the person reads has to say that rather than
     * "wrong username or password".
     */
    public static final URI SESSION_CLOSED           = URI.create(BASE + "session-closed");
    /** A newer session replaced the token's session. */
    public static final URI SESSION_SUPERSEDED          = URI.create(BASE + "session-superseded");
    /** A route that does not exist in this service. The SAME type the gateway uses. */
    public static final URI ROUTE_NOT_FOUND         = URI.create(BASE + "route-not-found");
    /** The account is not active. */
    public static final URI PENDING_ACCOUNT         = URI.create(BASE + "pending-account");
    /** A platform operator suspended the account; it may not sign in until reactivated. */
    public static final URI ACCOUNT_SUSPENDED       = URI.create(BASE + "account-suspended");
    /** The account must change its password before continuing. */
    public static final URI PASSWORD_CHANGE_REQUIRED = URI.create(BASE + "password-change-required");
    /** The account must finish first-login onboarding. */
    public static final URI ONBOARDING_PENDING     = URI.create(BASE + "onboarding-pending");
    /** The email address is not authorized for registration. */
    public static final URI EMAIL_NOT_WHITELISTED      = URI.create(BASE + "email-not-whitelisted");
    /** The route used to exist and no longer accepts requests. */
    public static final URI ENDPOINT_REMOVED           = URI.create(BASE + "endpoint-removed");
    /** The authenticated identity cannot perform the operation. */
    public static final URI ACCESS_DENIED          = URI.create(BASE + "access-denied");
    /** A tenant request asserted an organization different from the signed header. */
    public static final URI ORGANIZATION_MISMATCH = URI.create(BASE + "organization-mismatch");
    /** A tenant service request did not carry its signed organization context. */
    public static final URI ORGANIZATION_REQUIRED = URI.create(BASE + "organization-required");
    /** The operation would remove the last active administrator. */
    public static final URI LAST_ADMIN             = URI.create(BASE + "last-admin");
    /** A change would give someone a permission the actor does not hold. */
    public static final URI PERMISSION_ESCALATION   = URI.create(BASE + "permission-escalation");
    /** A permission code that the catalogue does not declare. */
    public static final URI UNKNOWN_PERMISSION      = URI.create(BASE + "unknown-permission");
    /** A permission whose scope the account cannot hold. */
    public static final URI PERMISSION_WRONG_SCOPE  = URI.create(BASE + "permission-wrong-scope");
    /** The change would leave an organization without an administrator. */
    public static final URI LAST_ORG_ADMIN          = URI.create(BASE + "last-org-admin");
    /** The change clashes with the current state of packs or assignments. */
    public static final URI PERMISSION_CONFLICT     = URI.create(BASE + "permission-conflict");
    /** Another live pack of the same scope already has that name. */
    public static final URI PERMISSION_PACK_NAME_TAKEN = URI.create(BASE + "permission-pack-name-taken");
    /** Another organization already has that name. */
    public static final URI ORGANIZATION_NAME_TAKEN = URI.create(BASE + "organization-name-taken");
    /** Another organization already has that slug. */
    public static final URI ORGANIZATION_SLUG_TAKEN = URI.create(BASE + "organization-slug-taken");
    /** The requested account-state transition is not permitted. */
    public static final URI INVALID_TRANSITION      = URI.create(BASE + "invalid-transition");
    /** The email address is already assigned to an active record. */
    public static final URI DUPLICATE_EMAIL          = URI.create(BASE + "duplicate-email");
    /** The email already belongs to an account with the role being invited. */
    public static final URI ALREADY_REGISTERED       = URI.create(BASE + "already-registered");
    /** The email already belongs to an account with a different role. */
    public static final URI ALREADY_REGISTERED_OTHER_ROLE = URI.create(BASE + "already-registered-other-role");
    /** The legajo is already assigned to an active record. */
    public static final URI DUPLICATE_LEGAJO         = URI.create(BASE + "duplicate-legajo");
    /** The supplied one-time code is invalid or expired. */
    public static final URI INVALID_CODE          = URI.create(BASE + "invalid-code");
    /**
     * A single-use link (account activation, password reset) that is expired,
     * already used or non-existent. Kept apart from `invalid-code` because
     * the screen and the way out differ: a code is typed again, a link has to
     * be requested anew.
     */
    public static final URI INVALID_LINK          = URI.create(BASE + "invalid-link");
    /** DEC-24: the SAME type the gateway uses for its per-IP limit. */
    public static final URI TOO_MANY_ATTEMPTS      = URI.create(BASE + "too-many-attempts");

    /** Data-subject rights (ARCO): see docs/privacy/ and docs/ERROR-CODES.md. */
    public static final URI DATA_REQUEST_NOT_FOUND = URI.create(BASE + "data-request-not-found");
    /** The person already has an open request of this type. */
    public static final URI DATA_REQUEST_ALREADY_OPEN = URI.create(BASE + "data-request-already-open");
    /** The action does not apply in the current state of the request. */
    public static final URI DATA_REQUEST_INVALID_STATE = URI.create(BASE + "data-request-invalid-state");
    /** Too many requests in the last 24 hours. */
    public static final URI DATA_REQUEST_RATE_LIMITED = URI.create(BASE + "data-request-rate-limited");
    /** This kind of requester may not file this kind of request. */
    public static final URI DATA_REQUEST_REQUESTER_NOT_ALLOWED =
            URI.create(BASE + "data-request-requester-not-allowed");
    /** Nobody acts on their own request (only the person desists). */
    public static final URI DATA_REQUEST_OWN = URI.create(BASE + "data-request-own");
    /** The action needs a fresh password and second-factor confirmation. */
    public static final URI PRIVACY_CONFIRMATION_REQUIRED = URI.create(BASE + "privacy-confirmation-required");
    /** The typed scope does not match the one the action applies to. */
    public static final URI PRIVACY_SCOPE_MISMATCH = URI.create(BASE + "privacy-scope-mismatch");
    /** Sealed identity missing, out of scope or past its retention term. */
    public static final URI SEALED_IDENTITY_UNAVAILABLE = URI.create(BASE + "sealed-identity-unavailable");
    /** The evidence file is not a PDF, JPEG or PNG. */
    public static final URI EVIDENCE_TYPE_NOT_ALLOWED = URI.create(BASE + "evidence-type-not-allowed");
    /** The evidence file is larger than the limit. */
    public static final URI EVIDENCE_TOO_LARGE = URI.create(BASE + "evidence-too-large");
    /** The evidence does not exist for the caller. */
    public static final URI EVIDENCE_NOT_FOUND = URI.create(BASE + "evidence-not-found");
    /** The batch does not allow that action in its current state. */
    public static final URI DATA_BATCH_INVALID_STATE = URI.create(BASE + "data-batch-invalid-state");
    /** The organization reached its daily erasure limit. */
    public static final URI DATA_BATCH_DAILY_LIMIT = URI.create(BASE + "data-batch-daily-limit");
    /** A sensitive read needs an active privacy elevation. */
    public static final URI PRIVACY_ELEVATION_REQUIRED = URI.create(BASE + "privacy-elevation-required");
    /** Resolvers must have an authenticator app (TOTP) enabled. */
    public static final URI PRIVACY_TOTP_REQUIRED = URI.create(BASE + "privacy-totp-required");
    /** A retention term was refused by the platform floors. */
    public static final URI RETENTION_TERM_REFUSED = URI.create(BASE + "retention-term-refused");
    /** The retention template is not in a state that allows this. */
    public static final URI RETENTION_TEMPLATE_INVALID_STATE =
            URI.create(BASE + "retention-template-invalid-state");
    /** A second org admin must approve first. */
    public static final URI RETENTION_SECOND_APPROVER_REQUIRED =
            URI.create(BASE + "retention-second-approver-required");

    /** Git-provider linking (§6 of SPEC-git-provider-linking). */
    public static final URI PROVIDER_NOT_SUPPORTED   = URI.create(BASE + "provider-not-supported");
    /** The provider-link state is missing, malformed, expired, or consumed. */
    public static final URI INVALID_LINK_STATE       = URI.create(BASE + "invalid-link-state");
    /** The provider-link state belongs to a different user. */
    public static final URI LINK_USER_MISMATCH       = URI.create(BASE + "link-user-mismatch");
    /** The user already has an active link for the provider. */
    public static final URI PROVIDER_ALREADY_LINKED  = URI.create(BASE + "provider-already-linked");
    /** The external provider account is linked to another user. */
    public static final URI PROVIDER_ACCOUNT_TAKEN   = URI.create(BASE + "provider-account-taken");
    /** The requested provider link does not exist. */
    public static final URI PROVIDER_NOT_LINKED      = URI.create(BASE + "provider-not-linked");
    /** The provider could not complete the requested operation. */
    public static final URI PROVIDER_UNAVAILABLE     = URI.create(BASE + "provider-unavailable");
    /** The provider returned an identity with a username outside its own format rules. */
    public static final URI PROVIDER_INVALID_IDENTITY = URI.create(BASE + "provider-invalid-identity");
    /** GitHub did not return an eligible primary verified author email. */
    public static final URI GITHUB_EMAIL_UNAVAILABLE = URI.create(BASE + "github-email-unavailable");
    /** GitHub email permission was not granted to the OAuth application. */
    public static final URI GITHUB_EMAIL_PERMISSION_REQUIRED = URI.create(BASE + "github-email-permission-required");
    /**
     * The verified GitHub email does not match the account email (DEC-54).
     * The link is not created; the caller fixes the address at GitHub and
     * retries with a fresh {@code start}.
     */
    public static final URI GITHUB_EMAIL_MISMATCH = URI.create(BASE + "github-email-mismatch");

    /** The avatar content type or size is not allowed. */
    public static final URI INVALID_AVATAR           = URI.create(BASE + "invalid-avatar");
    /** The avatar object was never uploaded (or the upload URL expired). */
    public static final URI AVATAR_NOT_UPLOADED      = URI.create(BASE + "avatar-not-uploaded");
    /** Another avatar change for the same user was saved first. */
    public static final URI AVATAR_CONFLICT          = URI.create(BASE + "avatar-conflict");
    /** The banner content type, size or bytes are not allowed. */
    public static final URI INVALID_BANNER           = URI.create(BASE + "invalid-banner");
    /** The banner object was never uploaded (or the upload URL expired). */
    public static final URI BANNER_NOT_UPLOADED      = URI.create(BASE + "banner-not-uploaded");
    /** Another banner change for the same user was saved first. */
    public static final URI BANNER_CONFLICT          = URI.create(BASE + "banner-conflict");
    /** The organization logo content type, size or bytes are not allowed. */
    public static final URI INVALID_LOGO             = URI.create(BASE + "invalid-logo");
    /** The organization logo object was never uploaded (or the upload URL expired). */
    public static final URI LOGO_NOT_UPLOADED        = URI.create(BASE + "logo-not-uploaded");
    /** The object storage is not configured or did not respond. */
    public static final URI STORAGE_UNAVAILABLE      = URI.create(BASE + "storage-unavailable");
    /** The asset type or size is not allowed, or its bytes do not match. */
    public static final URI INVALID_ASSET            = URI.create(BASE + "invalid-asset");
    /** The asset object was never uploaded (or the URL expired). */
    public static final URI ASSET_NOT_UPLOADED       = URI.create(BASE + "asset-not-uploaded");
    /** No asset exists for the requested hash. */
    public static final URI ASSET_NOT_FOUND          = URI.create(BASE + "asset-not-found");
    /** No non-deleted account exists for the requested user id. */
    public static final URI USER_NOT_FOUND           = URI.create(BASE + "user-not-found");
    /** Every confirm slot of this instance is taken; retry shortly. */
    public static final URI ASSET_BUSY               = URI.create(BASE + "asset-busy");
    /** The asset bucket quota is exhausted. */
    public static final URI STORAGE_QUOTA_EXCEEDED   = URI.create(BASE + "storage-quota-exceeded");

    /**
     * A magic-link invitation that is unknown, expired, already used or
     * administratively revoked. One type for all four, on purpose: telling
     * them apart would be an oracle about other people's links.
     */
    public static final URI INVALID_INVITATION       = URI.create(BASE + "invalid-invitation");
    /** The invitation is burned after exhausting its wrong-code budget. */
    public static final URI INVITATION_LOCKED        = URI.create(BASE + "invitation-locked");
    /** An invitation can no longer be completed as it was issued: ask for a new one. */
    public static final URI INVITATION_NO_LONGER_VALID = URI.create(BASE + "invitation-no-longer-valid");
    /** Courses did not answer the roster check; the request is retryable. */
    public static final URI COURSE_UNAVAILABLE       = URI.create(BASE + "course-unavailable");
    /** That backup address belongs to another active account. */
    public static final URI SECONDARY_EMAIL_TAKEN    = URI.create(BASE + "secondary-email-taken");
    /** The address is missing. */
    public static final URI INSTITUTIONAL_EMAIL      = URI.create(BASE + "institutional-email");
    /** The backup address is the same as the account main e-mail. */
    public static final URI SAME_AS_MAIN_EMAIL       = URI.create(BASE + "same-as-main-email");
    /** A resend was asked for a backup address that is already verified. */
    public static final URI SECONDARY_ALREADY_VERIFIED = URI.create(BASE + "secondary-already-verified");
    /** A resend or confirm was asked and no backup address is stored. */
    public static final URI SECONDARY_NOT_FOUND      = URI.create(BASE + "secondary-not-found");
    /** The confirm address is not the one waiting for the code. */
    public static final URI PENDING_MISMATCH         = URI.create(BASE + "pending-mismatch");
    /** The trusted device does not exist, is not the caller's or has expired. */
    public static final URI TRUSTED_DEVICE_NOT_FOUND = URI.create(BASE + "trusted-device-not-found");
    /** A login code was asked for on a backup address that is not verified. */
    public static final URI SECONDARY_NOT_VERIFIED   = URI.create(BASE + "secondary-not-verified");

    /** The backup address is replaced and the request did not accept it. */
    public static final URI REPLACEMENT_REQUIRED     = URI.create(BASE + "replacement-required");
    /** The new address would unlink Google and the request did not accept it. */
    public static final URI GOOGLE_UNLINK_REQUIRED   = URI.create(BASE + "google-unlink-required");
    /** The account already has a Google account linked. */
    public static final URI GOOGLE_ALREADY_LINKED    = URI.create(BASE + "google-already-linked");
    /** That Google account belongs to another active account. */
    public static final URI GOOGLE_SUBJECT_TAKEN     = URI.create(BASE + "google-subject-taken");
    /** The Google token did not verify. */
    public static final URI INVALID_GOOGLE_CREDENTIAL = URI.create(BASE + "invalid-google-credential");
    /** No account has this Google account linked, or the account has none. */
    public static final URI GOOGLE_NOT_LINKED        = URI.create(BASE + "google-not-linked");
    /** The address Google now reports cannot be used as the backup address. */
    public static final URI GOOGLE_EMAIL_UNUSABLE    = URI.create(BASE + "google-email-unusable");
    /** Google sign-in is not configured. */
    public static final URI GOOGLE_UNAVAILABLE       = URI.create(BASE + "google-unavailable");
    /** TOTP was asked for on an account that already has it active. */
    public static final URI TOTP_ALREADY_ACTIVE      = URI.create(BASE + "totp-already-active");
    /** A TOTP action was asked for on an account that does not have it active. */
    public static final URI TOTP_NOT_ACTIVE          = URI.create(BASE + "totp-not-active");
    /** A TOTP code was confirmed but no setup is waiting for it. */
    public static final URI TOTP_SETUP_REQUIRED      = URI.create(BASE + "totp-setup-required");
    /** Two setups of the same account raced and this one lost. */
    public static final URI TOTP_SETUP_CONFLICT      = URI.create(BASE + "totp-setup-conflict");
    /** The password given to confirm an identity-sensitive action is wrong. */
    public static final URI INVALID_PASSWORD         = URI.create(BASE + "invalid-password");

    /** DEC-T05: publishing a new version before the configured cooldown elapsed. */
    public static final URI TERMS_COOLDOWN_NOT_ELAPSED   = URI.create(BASE + "terms-cooldown-not-elapsed");
    /** DEC-T05 scenario 7c: another version is already SCHEDULED. */
    public static final URI TERMS_VERSION_ALREADY_SCHEDULED = URI.create(BASE + "terms-version-already-scheduled");
    /** A non-DRAFT version cannot be deleted (DEC-T14). */
    public static final URI TERMS_VERSION_NOT_DELETABLE  = URI.create(BASE + "terms-version-not-deletable");
    /** The contract's own literal type for the TERMS gate (section 6). */
    public static final URI TERMS_PENDING                = URI.create(BASE + "terms-pending");
    /** No live terms version exists for the given id or versionCode. */
    public static final URI TERMS_VERSION_NOT_FOUND      = URI.create(BASE + "terms-version-not-found");
    /** The version is not a DRAFT, so it cannot be scheduled. */
    public static final URI TERMS_VERSION_NOT_DRAFT      = URI.create(BASE + "terms-version-not-draft");
    /** The version is not SCHEDULED, so its schedule cannot be cancelled. */
    public static final URI TERMS_VERSION_NOT_SCHEDULED  = URI.create(BASE + "terms-version-not-scheduled");
    /** The draft's own code is not higher than the currently ACTIVE version's. */
    public static final URI TERMS_VERSION_CODE_REGRESSIVE = URI.create(BASE + "terms-version-code-regressive");
    /** Only an ACTIVE or SCHEDULED version can be accepted. */
    public static final URI TERMS_VERSION_NOT_ACCEPTABLE = URI.create(BASE + "terms-version-not-acceptable");

    /** The request {@code Accept} header cannot be satisfied (406). */
    public static final URI NOT_ACCEPTABLE           = URI.create(BASE + "not-acceptable");
    /** A write conflicts with existing data and is neither an e-mail nor a legajo. */
    public static final URI CONFLICT                 = URI.create(BASE + "conflict");
    /** Unexpected failure; the body carries no internal detail. */
    public static final URI INTERNAL_ERROR           = URI.create(BASE + "internal-error");
    /** A dependency of this service did not answer (generic 503). */
    public static final URI SERVICE_UNAVAILABLE      = URI.create(BASE + "service-unavailable");
    /** A dependency of this service answered something unusable (generic 502). */
    public static final URI BAD_GATEWAY              = URI.create(BASE + "bad-gateway");

    private ErrorTypes() { }
}
