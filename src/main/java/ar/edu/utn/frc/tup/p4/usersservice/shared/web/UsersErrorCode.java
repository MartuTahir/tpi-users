package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.springframework.http.HttpStatus;

import java.net.URI;

/**
 * Every {@code code} this service puts in an error body (issue #159).
 *
 * <p>The front picks its text by {@code code}, so a constant is never renamed
 * or reused: if it stops being emitted it is marked {@link Deprecated}. Only
 * codes the service actually emits belong here. Each constant keeps the
 * {@code type} URI that was already public, so adding a code changes nothing
 * the front reads today.
 */
// One documented constant per code exceeds the CommentSize and GodClass limits.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
public enum UsersErrorCode {

    /** Bean Validation, unreadable body, bad parameter, input rules. */
    VALIDATION_ERROR(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** The Accept header cannot be satisfied. */
    NOT_ACCEPTABLE(ErrorTypes.NOT_ACCEPTABLE, HttpStatus.NOT_ACCEPTABLE),
    /** The request Content-Type is not supported. */
    UNSUPPORTED_MEDIA_TYPE(ErrorTypes.UNSUPPORTED_MEDIA_TYPE, HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    /** The request body is bigger than the configured limit. */
    PAYLOAD_TOO_LARGE(ErrorTypes.VALIDATION, HttpStatus.PAYLOAD_TOO_LARGE),
    /** The HTTP verb is not supported on the route. */
    METHOD_NOT_ALLOWED(ErrorTypes.ROUTE_NOT_FOUND, HttpStatus.METHOD_NOT_ALLOWED),
    /** The route does not exist. */
    ROUTE_NOT_FOUND(ErrorTypes.ROUTE_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** The request carries no validated identity. */
    UNAUTHENTICATED(ErrorTypes.NOT_AUTHENTICATED, HttpStatus.UNAUTHORIZED),
    /** The caller is known but not allowed to do this. */
    FORBIDDEN(ErrorTypes.ACCESS_DENIED, HttpStatus.FORBIDDEN),
    /** The asserted organization differs from the signed gateway organization. */
    ORGANIZATION_MISMATCH(ErrorTypes.ORGANIZATION_MISMATCH, HttpStatus.FORBIDDEN),
    /** A tenant service call has no signed organization context. */
    ORGANIZATION_REQUIRED(ErrorTypes.ORGANIZATION_REQUIRED, HttpStatus.FORBIDDEN),
    /** A write conflicts with existing data (not e-mail, not legajo). */
    CONFLICT(ErrorTypes.CONFLICT, HttpStatus.CONFLICT),
    /** Unexpected failure; the body carries no internal detail. */
    INTERNAL_ERROR(ErrorTypes.INTERNAL_ERROR, HttpStatus.INTERNAL_SERVER_ERROR),
    /** A dependency did not answer; {@code params.dependency} names it. */
    SERVICE_UNAVAILABLE(ErrorTypes.SERVICE_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE),
    /** Ephemeral Notes storage or throttle is unavailable. */
    USERS_NOTES_UNAVAILABLE(ErrorTypes.NOTES_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE),
    /** A dependency answered something unusable; {@code params.dependency}. */
    BAD_GATEWAY(ErrorTypes.BAD_GATEWAY, HttpStatus.BAD_GATEWAY),

    /** A whitelist request is past its deadline. */
    USERS_WHITELIST_REQUEST_EXPIRED(ErrorTypes.WHITELIST_REQUEST_EXPIRED, HttpStatus.BAD_REQUEST),
    /** Wrong username or password. */
    USERS_INVALID_CREDENTIALS(ErrorTypes.INVALID_CREDENTIALS, HttpStatus.UNAUTHORIZED),
    /** The session is no longer active (the gateway emits it too). */
    USERS_SESSION_CLOSED(ErrorTypes.SESSION_CLOSED, HttpStatus.UNAUTHORIZED),
    /** Another device signed in (legacy single-session contract). */
    USERS_SESSION_SUPERSEDED(ErrorTypes.SESSION_SUPERSEDED, HttpStatus.UNAUTHORIZED),
    /** The account is not active; {@code params.accountStatus}. */
    USERS_PENDING_ACCOUNT(ErrorTypes.PENDING_ACCOUNT, HttpStatus.FORBIDDEN),
    /** The account is suspended by a platform operator. */
    USERS_ACCOUNT_SUSPENDED(ErrorTypes.ACCOUNT_SUSPENDED, HttpStatus.FORBIDDEN),
    /** The password must be changed before continuing. */
    USERS_PASSWORD_CHANGE_REQUIRED(ErrorTypes.PASSWORD_CHANGE_REQUIRED, HttpStatus.FORBIDDEN),
    /** The onboarding is not complete. */
    USERS_ONBOARDING_PENDING(ErrorTypes.ONBOARDING_PENDING, HttpStatus.FORBIDDEN),
    /** The e-mail is not institutional or not enabled. */
    USERS_EMAIL_NOT_WHITELISTED(ErrorTypes.EMAIL_NOT_WHITELISTED, HttpStatus.FORBIDDEN),
    /** Staff registration without an invitation was removed. */
    USERS_ENDPOINT_REMOVED(ErrorTypes.ENDPOINT_REMOVED, HttpStatus.GONE),
    /** The operation would leave the platform without an ADMIN. */
    USERS_LAST_ADMIN(ErrorTypes.LAST_ADMIN, HttpStatus.CONFLICT),
    /** The change would give someone a permission the actor does not hold. */
    USERS_PERMISSION_ESCALATION(ErrorTypes.PERMISSION_ESCALATION, HttpStatus.FORBIDDEN),
    /** The permission code is not in the catalogue. */
    USERS_UNKNOWN_PERMISSION(ErrorTypes.UNKNOWN_PERMISSION, HttpStatus.UNPROCESSABLE_ENTITY),
    /** The account kind cannot hold the permission or pack. */
    USERS_PERMISSION_WRONG_SCOPE(ErrorTypes.PERMISSION_WRONG_SCOPE, HttpStatus.UNPROCESSABLE_ENTITY),
    /** The change would leave the organization without an administrator. */
    USERS_LAST_ORG_ADMIN(ErrorTypes.LAST_ORG_ADMIN, HttpStatus.CONFLICT),
    /** The change clashes with the current state of packs or assignments. */
    USERS_PERMISSION_CONFLICT(ErrorTypes.PERMISSION_CONFLICT, HttpStatus.CONFLICT),
    /** Another live pack of the same scope already has that name. */
    USERS_PERMISSION_PACK_NAME_TAKEN(ErrorTypes.PERMISSION_PACK_NAME_TAKEN, HttpStatus.CONFLICT),
    /** Another organization already has that name. */
    USERS_ORGANIZATION_NAME_TAKEN(ErrorTypes.ORGANIZATION_NAME_TAKEN, HttpStatus.CONFLICT),
    /** Another organization already has that slug. */
    USERS_ORGANIZATION_SLUG_TAKEN(ErrorTypes.ORGANIZATION_SLUG_TAKEN, HttpStatus.CONFLICT),
    /** The account-state change is not allowed; {@code from}, {@code to}. */
    USERS_INVALID_TRANSITION(ErrorTypes.INVALID_TRANSITION, HttpStatus.CONFLICT),
    /** An active account already has that e-mail. */
    USERS_DUPLICATE_EMAIL(ErrorTypes.DUPLICATE_EMAIL, HttpStatus.CONFLICT),
    /** The e-mail is already registered with the requested role. */
    USERS_ALREADY_REGISTERED(ErrorTypes.ALREADY_REGISTERED, HttpStatus.CONFLICT),
    /** The e-mail is registered with another role; {@code currentRole}. */
    USERS_ALREADY_REGISTERED_OTHER_ROLE(ErrorTypes.ALREADY_REGISTERED_OTHER_ROLE, HttpStatus.CONFLICT),
    /** The legajo is already used. */
    USERS_DUPLICATE_LEGAJO(ErrorTypes.DUPLICATE_LEGAJO, HttpStatus.CONFLICT),
    /** The one-time code is wrong or expired. */
    USERS_INVALID_CODE(ErrorTypes.INVALID_CODE, HttpStatus.BAD_REQUEST),
    /** The single-use link is invalid or expired. */
    USERS_INVALID_LINK(ErrorTypes.INVALID_LINK, HttpStatus.BAD_REQUEST),
    /** Locked out by attempts; {@code retryAfterSeconds}. */
    USERS_TOO_MANY_ATTEMPTS(ErrorTypes.TOO_MANY_ATTEMPTS, HttpStatus.TOO_MANY_REQUESTS),
    /** The git hosting provider is not available. */
    USERS_PROVIDER_NOT_SUPPORTED(ErrorTypes.PROVIDER_NOT_SUPPORTED, HttpStatus.BAD_REQUEST),
    /** The OAuth link state is invalid or expired. */
    USERS_INVALID_LINK_STATE(ErrorTypes.INVALID_LINK_STATE, HttpStatus.BAD_REQUEST),
    /** The authorization was started by another session. */
    USERS_LINK_USER_MISMATCH(ErrorTypes.LINK_USER_MISMATCH, HttpStatus.CONFLICT),
    /** The user already linked that provider; {@code provider}. */
    USERS_PROVIDER_ALREADY_LINKED(ErrorTypes.PROVIDER_ALREADY_LINKED, HttpStatus.CONFLICT),
    /** The provider account belongs to another user; {@code provider}. */
    USERS_PROVIDER_ACCOUNT_TAKEN(ErrorTypes.PROVIDER_ACCOUNT_TAKEN, HttpStatus.CONFLICT),
    /** There is no active link with that provider. */
    USERS_PROVIDER_NOT_LINKED(ErrorTypes.PROVIDER_NOT_LINKED, HttpStatus.NOT_FOUND),
    /** The trusted device is unknown, not the caller's or expired (one answer for all three). */
    USERS_TRUSTED_DEVICE_NOT_FOUND(ErrorTypes.TRUSTED_DEVICE_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** The provider returned an invalid identity. */
    USERS_PROVIDER_INVALID_IDENTITY(ErrorTypes.PROVIDER_INVALID_IDENTITY, HttpStatus.BAD_GATEWAY),
    /** GitHub returned no verified primary e-mail. */
    USERS_GITHUB_EMAIL_UNAVAILABLE(ErrorTypes.GITHUB_EMAIL_UNAVAILABLE, HttpStatus.BAD_GATEWAY),
    /** The GitHub e-mail permission was not granted. */
    USERS_GITHUB_EMAIL_PERMISSION_REQUIRED(ErrorTypes.GITHUB_EMAIL_PERMISSION_REQUIRED, HttpStatus.BAD_GATEWAY),
    /** The provider e-mail differs from the account e-mail. */
    USERS_GITHUB_EMAIL_MISMATCH(ErrorTypes.GITHUB_EMAIL_MISMATCH, HttpStatus.CONFLICT),
    /** The avatar has a disallowed type, size or content. */
    USERS_INVALID_AVATAR(ErrorTypes.INVALID_AVATAR, HttpStatus.BAD_REQUEST),
    /** No avatar was uploaded for that key. */
    USERS_AVATAR_NOT_UPLOADED(ErrorTypes.AVATAR_NOT_UPLOADED, HttpStatus.BAD_REQUEST),
    /** Another avatar change was saved first. */
    USERS_AVATAR_CONFLICT(ErrorTypes.AVATAR_CONFLICT, HttpStatus.CONFLICT),
    /** The banner has a disallowed type, size or content. */
    USERS_INVALID_BANNER(ErrorTypes.INVALID_BANNER, HttpStatus.BAD_REQUEST),
    /** No banner was uploaded for that key. */
    USERS_BANNER_NOT_UPLOADED(ErrorTypes.BANNER_NOT_UPLOADED, HttpStatus.NOT_FOUND),
    /** Another banner change was saved first. */
    USERS_BANNER_CONFLICT(ErrorTypes.BANNER_CONFLICT, HttpStatus.CONFLICT),
    /** The organization logo has a disallowed type, size or content. */
    USERS_INVALID_LOGO(ErrorTypes.INVALID_LOGO, HttpStatus.BAD_REQUEST),
    /** No organization logo was uploaded for that key. */
    USERS_LOGO_NOT_UPLOADED(ErrorTypes.LOGO_NOT_UPLOADED, HttpStatus.BAD_REQUEST),
    /** The asset has a disallowed type, size or content. */
    USERS_INVALID_ASSET(ErrorTypes.INVALID_ASSET, HttpStatus.BAD_REQUEST),
    /** No asset was uploaded for that key. */
    USERS_ASSET_NOT_UPLOADED(ErrorTypes.ASSET_NOT_UPLOADED, HttpStatus.BAD_REQUEST),
    /** No asset exists for that hash. */
    USERS_ASSET_NOT_FOUND(ErrorTypes.ASSET_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** No such user. */
    USERS_USER_NOT_FOUND(ErrorTypes.USER_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** Asset processing is saturated; {@code retryAfterSeconds}. */
    USERS_ASSET_BUSY(ErrorTypes.ASSET_BUSY, HttpStatus.TOO_MANY_REQUESTS),
    /** The asset storage is full. */
    USERS_STORAGE_QUOTA_EXCEEDED(ErrorTypes.STORAGE_QUOTA_EXCEEDED, HttpStatus.INSUFFICIENT_STORAGE),
    /** The invitation is invalid, expired, used or revoked. */
    USERS_INVALID_INVITATION(ErrorTypes.INVALID_INVITATION, HttpStatus.NOT_FOUND),
    /** Too many wrong course codes burned the invitation. */
    USERS_INVITATION_LOCKED(ErrorTypes.INVITATION_LOCKED, HttpStatus.CONFLICT),
    /** Whoever invited can no longer give what the invitation carried, or a pack is gone. */
    USERS_INVITATION_NO_LONGER_VALID(ErrorTypes.INVITATION_NO_LONGER_VALID, HttpStatus.CONFLICT),
    /** The backup address belongs to another account. */
    USERS_SECONDARY_EMAIL_TAKEN(ErrorTypes.SECONDARY_EMAIL_TAKEN, HttpStatus.CONFLICT),
    /** The backup or Google address is missing. The type name is kept for compatibility. */
    USERS_INSTITUTIONAL_EMAIL(ErrorTypes.INSTITUTIONAL_EMAIL, HttpStatus.BAD_REQUEST),
    /** The backup address equals the account main e-mail. */
    USERS_SAME_AS_MAIN_EMAIL(ErrorTypes.SAME_AS_MAIN_EMAIL, HttpStatus.BAD_REQUEST),
    /** The backup address is already verified. */
    USERS_SECONDARY_ALREADY_VERIFIED(ErrorTypes.SECONDARY_ALREADY_VERIFIED, HttpStatus.CONFLICT),
    /** The account has no backup address. */
    USERS_SECONDARY_NOT_FOUND(ErrorTypes.SECONDARY_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** The e-mail is not the one waiting for the code. */
    USERS_PENDING_MISMATCH(ErrorTypes.PENDING_MISMATCH, HttpStatus.BAD_REQUEST),
    /** The backup address is not verified. */
    USERS_SECONDARY_NOT_VERIFIED(ErrorTypes.SECONDARY_NOT_VERIFIED, HttpStatus.CONFLICT),
    /** The backup replacement was not accepted. */
    USERS_REPLACEMENT_REQUIRED(ErrorTypes.REPLACEMENT_REQUIRED, HttpStatus.CONFLICT),
    /** Saving the address unlinks Google and was not accepted. */
    USERS_GOOGLE_UNLINK_REQUIRED(ErrorTypes.GOOGLE_UNLINK_REQUIRED, HttpStatus.CONFLICT),
    /** The account already has Google linked. */
    USERS_GOOGLE_ALREADY_LINKED(ErrorTypes.GOOGLE_ALREADY_LINKED, HttpStatus.CONFLICT),
    /** The Google account belongs to another user. */
    USERS_GOOGLE_SUBJECT_TAKEN(ErrorTypes.GOOGLE_SUBJECT_TAKEN, HttpStatus.CONFLICT),
    /** The Google credential could not be validated. */
    USERS_INVALID_GOOGLE_CREDENTIAL(ErrorTypes.INVALID_GOOGLE_CREDENTIAL, HttpStatus.BAD_REQUEST),
    /** No Google link: 401 on sign-in, 404 on unlink. */
    USERS_GOOGLE_NOT_LINKED(ErrorTypes.GOOGLE_NOT_LINKED, HttpStatus.UNAUTHORIZED),
    /** Google reports an address that cannot be used. */
    USERS_GOOGLE_EMAIL_UNUSABLE(ErrorTypes.GOOGLE_EMAIL_UNUSABLE, HttpStatus.CONFLICT),
    /** TOTP is already active on the account. */
    USERS_TOTP_ALREADY_ACTIVE(ErrorTypes.TOTP_ALREADY_ACTIVE, HttpStatus.CONFLICT),
    /** TOTP is not active on the account. */
    USERS_TOTP_NOT_ACTIVE(ErrorTypes.TOTP_NOT_ACTIVE, HttpStatus.CONFLICT),
    /** A TOTP code was confirmed with no setup pending. */
    USERS_TOTP_SETUP_REQUIRED(ErrorTypes.TOTP_SETUP_REQUIRED, HttpStatus.CONFLICT),
    /** Two TOTP changes raced and this one lost. */
    USERS_TOTP_SETUP_CONFLICT(ErrorTypes.TOTP_SETUP_CONFLICT, HttpStatus.CONFLICT),
    /** The password confirming a sensitive action is wrong. */
    USERS_INVALID_PASSWORD(ErrorTypes.INVALID_PASSWORD, HttpStatus.BAD_REQUEST),
    /** The accepted terms are not the current ones; {@code currentVersion}. */
    USERS_TERMS_VERSION_OUTDATED(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** A GESTOR or ADMIN tried to deactivate their own account; {@code role}. */
    USERS_CANNOT_DEACTIVATE_SELF(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** A GESTOR tried to change their own role; {@code role}. */
    USERS_CANNOT_CHANGE_OWN_ROLE(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** The caller tried to close the session they are using. */
    USERS_CANNOT_CLOSE_CURRENT_SESSION(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** The onboarding cannot close before the guided tour is completed. */
    USERS_ONBOARDING_TOUR_INCOMPLETE(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** A concurrent approval whitelisted the e-mail while this request was being approved. */
    USERS_EMAIL_ALREADY_WHITELISTED(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** The e-mail of the request is already whitelisted under another role. */
    USERS_EMAIL_WHITELISTED_UNDER_OTHER_ROLE(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** The whitelist request was already approved or rejected. */
    USERS_WHITELIST_REQUEST_ALREADY_RESOLVED(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),

    /** DEC-T05: publishing a new version before the configured cooldown elapsed. */
    USERS_TERMS_COOLDOWN_NOT_ELAPSED(ErrorTypes.TERMS_COOLDOWN_NOT_ELAPSED, HttpStatus.CONFLICT),
    /** DEC-T05 scenario 7c: another version is already SCHEDULED. */
    USERS_TERMS_VERSION_ALREADY_SCHEDULED(
            ErrorTypes.TERMS_VERSION_ALREADY_SCHEDULED, HttpStatus.CONFLICT),
    /** A non-DRAFT version cannot be deleted (DEC-T14). */
    USERS_TERMS_VERSION_NOT_DELETABLE(ErrorTypes.TERMS_VERSION_NOT_DELETABLE, HttpStatus.CONFLICT),
    /** The TERMS gate: the current version must be accepted before continuing. */
    USERS_TERMS_PENDING(ErrorTypes.TERMS_PENDING, HttpStatus.FORBIDDEN),
    /** No live terms version matches the given id or versionCode. */
    USERS_TERMS_VERSION_NOT_FOUND(ErrorTypes.TERMS_VERSION_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** The version is not a DRAFT, so it cannot be scheduled. */
    USERS_TERMS_VERSION_NOT_DRAFT(ErrorTypes.TERMS_VERSION_NOT_DRAFT, HttpStatus.CONFLICT),
    /** The version is not SCHEDULED, so its schedule cannot be cancelled. */
    USERS_TERMS_VERSION_NOT_SCHEDULED(ErrorTypes.TERMS_VERSION_NOT_SCHEDULED, HttpStatus.CONFLICT),
    /** The draft's own code is not higher than the currently ACTIVE version's. */
    USERS_TERMS_VERSION_CODE_REGRESSIVE(
            ErrorTypes.TERMS_VERSION_CODE_REGRESSIVE, HttpStatus.CONFLICT),
    /** Only an ACTIVE or SCHEDULED version can be accepted. */
    USERS_TERMS_VERSION_NOT_ACCEPTABLE(ErrorTypes.TERMS_VERSION_NOT_ACCEPTABLE, HttpStatus.CONFLICT),

    /** Field code: a required field is missing or blank. */
    VALIDATION_REQUIRED(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: shorter than allowed; {@code min}. */
    VALIDATION_TOO_SHORT(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: longer than allowed; {@code max}. */
    VALIDATION_TOO_LONG(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: outside the allowed range; {@code min}, {@code max}. */
    VALIDATION_OUT_OF_RANGE(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: the format is wrong. */
    VALIDATION_INVALID_FORMAT(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: the value is not acceptable for another reason. */
    VALIDATION_INVALID_VALUE(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: the password is on the list of common passwords. */
    USERS_PASSWORD_TOO_COMMON(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: the password confirmation differs from the password. */
    USERS_PASSWORD_MISMATCH(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Field code: the new password is the same as the current one. */
    USERS_PASSWORD_SAME_AS_CURRENT(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST),
    /** Data request: no such request, or it is not visible to the caller (404). */
    USERS_DATA_REQUEST_NOT_FOUND(ErrorTypes.DATA_REQUEST_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** Data request: the person already has one open of this type. */
    USERS_DATA_REQUEST_ALREADY_OPEN(ErrorTypes.DATA_REQUEST_ALREADY_OPEN, HttpStatus.CONFLICT),
    /** Data request: the action does not apply in the current state. */
    USERS_DATA_REQUEST_INVALID_STATE(ErrorTypes.DATA_REQUEST_INVALID_STATE, HttpStatus.CONFLICT),
    /** Data request: five requests in the last 24 hours. */
    USERS_DATA_REQUEST_RATE_LIMITED(ErrorTypes.DATA_REQUEST_RATE_LIMITED, HttpStatus.TOO_MANY_REQUESTS),
    /** Data request: this requester type may not file this type. */
    USERS_DATA_REQUEST_REQUESTER_NOT_ALLOWED(ErrorTypes.DATA_REQUEST_REQUESTER_NOT_ALLOWED, HttpStatus.FORBIDDEN),
    /** Data request: nobody acts on their own request. */
    USERS_DATA_REQUEST_OWN(ErrorTypes.DATA_REQUEST_OWN, HttpStatus.FORBIDDEN),
    /** Privacy: a fresh password and second factor are required. */
    USERS_PRIVACY_CONFIRMATION_REQUIRED(ErrorTypes.PRIVACY_CONFIRMATION_REQUIRED, HttpStatus.FORBIDDEN),
    /** Privacy: the typed scope does not match. */
    USERS_PRIVACY_SCOPE_MISMATCH(ErrorTypes.PRIVACY_SCOPE_MISMATCH, HttpStatus.BAD_REQUEST),
    /** Privacy: the sealed identity does not exist for the caller or its term ended. */
    USERS_SEALED_IDENTITY_UNAVAILABLE(ErrorTypes.SEALED_IDENTITY_UNAVAILABLE, HttpStatus.NOT_FOUND),
    /** Privacy: the evidence file is not a PDF, JPEG or PNG. */
    USERS_EVIDENCE_TYPE_NOT_ALLOWED(ErrorTypes.EVIDENCE_TYPE_NOT_ALLOWED, HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    /** Privacy: the evidence file is larger than the limit. */
    USERS_EVIDENCE_TOO_LARGE(ErrorTypes.EVIDENCE_TOO_LARGE, HttpStatus.PAYLOAD_TOO_LARGE),
    /** Privacy: the evidence does not exist for the caller. */
    USERS_EVIDENCE_NOT_FOUND(ErrorTypes.EVIDENCE_NOT_FOUND, HttpStatus.NOT_FOUND),
    /** Privacy: the batch does not allow that action in its current state. */
    USERS_DATA_BATCH_INVALID_STATE(ErrorTypes.DATA_BATCH_INVALID_STATE, HttpStatus.CONFLICT),
    /** Privacy: the organization reached its daily erasure limit. */
    USERS_DATA_BATCH_DAILY_LIMIT(ErrorTypes.DATA_BATCH_DAILY_LIMIT, HttpStatus.CONFLICT),
    /** Privacy: a sensitive read needs an active elevation. */
    USERS_PRIVACY_ELEVATION_REQUIRED(ErrorTypes.PRIVACY_ELEVATION_REQUIRED, HttpStatus.FORBIDDEN),
    /** Privacy: the resolver must enable TOTP first. */
    USERS_PRIVACY_TOTP_REQUIRED(ErrorTypes.PRIVACY_TOTP_REQUIRED, HttpStatus.FORBIDDEN),
    /** Retention: a term was refused by the platform floors. */
    USERS_RETENTION_TERM_REFUSED(ErrorTypes.RETENTION_TERM_REFUSED, HttpStatus.UNPROCESSABLE_ENTITY),
    /** Retention: the template state does not allow the action. */
    USERS_RETENTION_TEMPLATE_INVALID_STATE(ErrorTypes.RETENTION_TEMPLATE_INVALID_STATE, HttpStatus.CONFLICT),
    /** Retention: a second org admin must approve. */
    USERS_RETENTION_SECOND_APPROVER_REQUIRED(ErrorTypes.RETENTION_SECOND_APPROVER_REQUIRED, HttpStatus.CONFLICT),
    /** Field code: the text contains HTML, which is never accepted. */
    USERS_CONTAINS_HTML(ErrorTypes.VALIDATION, HttpStatus.BAD_REQUEST);

    /** The public {@code type} URI that goes with this code by default. */
    private final URI problemType;

    /** The HTTP status this code is normally answered with. */
    private final HttpStatus status;

    UsersErrorCode(URI defaultType, HttpStatus defaultStatus) {
        this.problemType = defaultType;
        this.status = defaultStatus;
    }

    /** @return the {@code type} URI that already identified this error */
    public URI type() {
        return problemType;
    }

    /** @return the HTTP status this code is normally answered with */
    public HttpStatus defaultStatus() {
        return status;
    }
}
