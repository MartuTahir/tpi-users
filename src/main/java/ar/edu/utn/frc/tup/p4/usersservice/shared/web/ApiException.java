package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import org.springframework.http.HttpStatus;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Every error this service can return, one factory per situation.
 *
 * <p>{@code title} and {@code detail} are in English on purpose: they are the
 * developer-facing half of RFC 9457. The frontend maps {@code type} to its
 * own Spanish copy, so a Spanish-speaking user never depends on this text.
 *
 * <p>Exception: the provider-link errors of DEC-54
 * ({@link #providerAlreadyLinked}, {@link #providerAccountTaken},
 * {@link #emailMismatch}) carry Spanish copy because the owner asked for those
 * cases to be readable without a front release.
 */
// One factory per error plus its rationale exceeds the 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public final class ApiException extends RuntimeException {

    // `title` and `detail` are in English on purpose. They are the
    // developer-facing half of RFC 9457: what a log line, a test report or
    // another team's engineer reads. The sentence the student reads is NOT
    // this one - the frontend maps `type` to its own Spanish copy, so the
    // wording can change without touching the backend and a Spanish-speaking
    // user never depends on an English string leaking through.
    // DEC-54 is the documented exception: the three provider-link errors above
    // ship Spanish copy at the owner's request.

    private static final long serialVersionUID = 1L;

    /** What separates the words of a root extra such as {@code retry_after_seconds}. */
    private static final char SNAKE_CASE_SEPARATOR = '_';

    /** Name of the {@code params} entry that tells which dependency failed. */
    private static final String PARAM_DEPENDENCY = "dependency";

    /** Name of the {@code params} entry that tells which git provider is involved. */
    private static final String PARAM_PROVIDER = "provider";

    /** Name of the {@code params} entry that tells a lower bound. */
    private static final String PARAM_MIN = "min";

    /** Name of the {@code params} entry that tells an upper bound. */
    private static final String PARAM_MAX = "max";

    /** Longest caller-supplied value echoed back in a {@code detail}. */
    public static final int MAX_REFLECTED = 64;

    /** Marks a reflected value that was cut. */
    private static final String ELLIPSIS = "...";

    /** Unit of a limit counted in characters. */
    public static final String UNIT_CHARACTERS = "characters";

    /** Unit of a limit counted in words. */
    public static final String UNIT_WORDS = "words";

    /** Unit of a limit counted in UTF-8 bytes. */
    public static final String UNIT_BYTES = "bytes";

    /** Unit of a limit counted in elements of a list, a map or an array. */
    public static final String UNIT_ITEMS = "items";

    /** Name of the {@code params} entry that tells what a limit is counted in. */
    private static final String PARAM_UNIT = "unit";

    /** Name of the {@code params} entry that lists the accepted values. */
    private static final String PARAM_ALLOWED = "allowed";

    /** Name of the {@code params} entry that tells the role involved. */
    private static final String PARAM_ROLE = "role";

    /** Title shared by every 400 for an invalid request. */
    private static final String TITLE_INVALID_REQUEST = "Invalid request";

    /** What replaces the hidden part of a masked e-mail address. */
    private static final String EMAIL_MASK = "***";

    /** HTTP status this error is reported with. */
    private final HttpStatus status;
    /** RFC 9457 problem type URI, distinct per error. */
    private final URI type;
    /** Stable, front-facing identifier of the error. */
    private final UsersErrorCode code;
    /** Short, developer-facing summary of the problem. */
    private final String title;
    /** Extra fields merged into the JSON error body. */
    private final Map<String, Object> extras = new LinkedHashMap<>();
    /** Named variables of the message, in camelCase. */
    private final Map<String, Object> params = new LinkedHashMap<>();
    /** One {@code {field, code, params}} item per invalid input field. */
    private final List<Map<String, Object>> errors = new ArrayList<>();

    /**
     * An error whose {@code type} is the one its code already carries.
     *
     * @param httpStatus HTTP status to report
     * @param errorCode stable identifier of the error
     * @param shortTitle short, developer-facing summary
     * @param detail developer-facing detail, passed as the exception message
     */
    private ApiException(HttpStatus httpStatus, UsersErrorCode errorCode, String shortTitle, String detail) {
        this(httpStatus, errorCode.type(), errorCode, shortTitle, detail);
    }

    /**
     * An error that keeps a {@code type} the front already knows although
     * several of them share the same code.
     *
     * @param httpStatus HTTP status to report
     * @param problemType RFC 9457 problem type URI
     * @param errorCode stable identifier of the error
     * @param shortTitle short, developer-facing summary
     * @param detail developer-facing detail, passed as the exception message
     */
    private ApiException(HttpStatus httpStatus, URI problemType, UsersErrorCode errorCode,
                         String shortTitle, String detail) {
        super(detail);
        this.status = httpStatus;
        this.type = problemType;
        this.code = errorCode;
        this.title = shortTitle;
    }

    // Adds a root extra (snake_case, read by the front) and mirrors it in `params`.
    private ApiException with(String key, Object value) {
        extras.put(key, value);
        return param(toCamelCase(key), value);
    }

    private ApiException param(String name, Object value) {
        params.put(name, value);
        return this;
    }

    private ApiException mergeParams(Map<String, Object> values) {
        params.putAll(values);
        return this;
    }

    /**
     * Adds an {@code errors[]} item. The value the caller sent is never part of it.
     *
     * @param field wire name of the invalid field, {@code null} when none applies
     * @param fieldCode code of the failure
     * @param fieldParams named variables of the failure, e.g. {@code min}, {@code max}
     * @return this exception
     */
    public ApiException withError(String field, UsersErrorCode fieldCode, Map<String, Object> fieldParams) {
        errors.add(ValidationErrors.item(field, fieldCode, fieldParams));
        return this;
    }

    private static String toCamelCase(String snakeCase) {
        StringBuilder camel = new StringBuilder(snakeCase.length());
        boolean upperNext = false;
        for (char c : snakeCase.toCharArray()) {
            if (c == SNAKE_CASE_SEPARATOR) {
                upperNext = true;
            } else {
                camel.append(upperNext ? Character.toUpperCase(c) : c);
                upperNext = false;
            }
        }
        return camel.toString();
    }

    /**
     * @param detail why the request is invalid
     * @return a 400 for a request that failed validation
     */
    public static ApiException validation(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.VALIDATION_ERROR, TITLE_INVALID_REQUEST, detail);
    }

    /** @return a retryable 503 without disclosing storage details */
    public static ApiException notesUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, UsersErrorCode.USERS_NOTES_UNAVAILABLE,
                "Notes unavailable", "Ephemeral notes are unavailable. Try again later.");
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the invalid field
     * @param fieldCode code of the failure in {@code errors[]}
     * @param fieldParams named variables of the failure
     * @return a 400 whose {@code errors[]} names the invalid field
     */
    public static ApiException validation(String detail, String field, UsersErrorCode fieldCode,
                                          Map<String, Object> fieldParams) {
        return validation(detail).withError(field, fieldCode, fieldParams);
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field that is missing or blank
     * @return a 400 for a required field
     */
    public static ApiException required(String detail, String field) {
        return validation(detail, field, UsersErrorCode.VALIDATION_REQUIRED, Map.of());
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field that is too short
     * @param min the shortest length accepted
     * @param unit what the length is counted in, e.g. {@link #UNIT_CHARACTERS}
     * @return a 400 for a value that is too short
     */
    public static ApiException tooShort(String detail, String field, Object min, String unit) {
        return validation(detail, field, UsersErrorCode.VALIDATION_TOO_SHORT, limit(PARAM_MIN, min, unit));
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field that is too long
     * @param max the longest length accepted
     * @param unit what the length is counted in, e.g. {@link #UNIT_BYTES}
     * @return a 400 for a value that is too long
     */
    public static ApiException tooLong(String detail, String field, Object max, String unit) {
        return validation(detail, field, UsersErrorCode.VALIDATION_TOO_LONG, limit(PARAM_MAX, max, unit));
    }

    private static Map<String, Object> limit(String name, Object bound, String unit) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(name, bound);
        values.put(PARAM_UNIT, unit);
        return values;
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field that is out of range
     * @param min the lowest value accepted
     * @param max the highest value accepted
     * @return a 400 for a number outside {@code min..max}
     */
    public static ApiException outOfRange(String detail, String field, Object min, Object max) {
        Map<String, Object> bounds = new LinkedHashMap<>();
        bounds.put(PARAM_MIN, min);
        bounds.put(PARAM_MAX, max);
        return validation(detail, field, UsersErrorCode.VALIDATION_OUT_OF_RANGE, bounds);
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field that is below its minimum
     * @param min the lowest value accepted
     * @return a 400 for a number below {@code min}, which has no upper bound
     */
    public static ApiException belowMinimum(String detail, String field, Object min) {
        return validation(detail, field, UsersErrorCode.VALIDATION_OUT_OF_RANGE, Map.of(PARAM_MIN, min));
    }

    /**
     * Caps a caller-supplied value before it is concatenated into a {@code detail},
     * so long input cannot flood the response or the logs.
     *
     * @param value the raw value, possibly null
     * @return the value, or its first {@link #MAX_REFLECTED} code points followed by an ellipsis
     */
    public static String reflected(String value) {
        // Counted in code points, so the cut never splits a surrogate pair into ill-formed text.
        if (value == null || value.codePointCount(0, value.length()) <= MAX_REFLECTED) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, MAX_REFLECTED)) + ELLIPSIS;
    }

    /**
     * @param detail why the request is invalid
     * @return a 400 for a malformed input that is not a JSON property (a cookie or header),
     *         so {@code errors[]} stays empty
     */
    public static ApiException invalidFormat(String detail) {
        return validation(detail);
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field with the wrong shape
     * @return a 400 for a value with an invalid format
     */
    public static ApiException invalidFormat(String detail, String field) {
        return validation(detail, field, UsersErrorCode.VALIDATION_INVALID_FORMAT, Map.of());
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field with the unacceptable value
     * @return a 400 for a value that is not acceptable; {@code params} never carries the
     *         value, and a {@code detail} that mentions it must cap it with {@link #reflected}
     */
    public static ApiException invalidValue(String detail, String field) {
        return validation(detail, field, UsersErrorCode.VALIDATION_INVALID_VALUE, Map.of());
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the field with the unacceptable value
     * @param allowed the values that would have been accepted, reported sorted as text
     * @return a 400 for a value outside a closed set; {@code params} never carries the
     *         value, and a {@code detail} that mentions it must cap it with {@link #reflected}
     */
    public static ApiException invalidValue(String detail, String field, Collection<?> allowed) {
        return validation(detail, field, UsersErrorCode.VALIDATION_INVALID_VALUE,
                Map.of(PARAM_ALLOWED, allowed.stream().map(String::valueOf).sorted().toList()));
    }

    /**
     * @param detail why the request is invalid
     * @param field wire name of the text field that contains HTML
     * @return a 400 for a text that carries markup
     */
    public static ApiException containsHtml(String detail, String field) {
        return validation(detail, field, UsersErrorCode.USERS_CONTAINS_HTML, Map.of());
    }

    /**
     * @param detail why the password is rejected
     * @return a 400 for a password on the list of common ones
     */
    public static ApiException passwordTooCommon(String detail) {
        return validation(detail, "password", UsersErrorCode.USERS_PASSWORD_TOO_COMMON, Map.of());
    }

    /**
     * @param detail why the confirmation is rejected
     * @return a 400 for a confirmation that differs from the password
     */
    public static ApiException passwordMismatch(String detail) {
        return validation(detail, "password_confirmation", UsersErrorCode.USERS_PASSWORD_MISMATCH, Map.of());
    }

    /**
     * @param detail why the new password is rejected
     * @return a 400 for a new password equal to the current one
     */
    public static ApiException passwordSameAsCurrent(String detail) {
        return validation(detail, "new_password", UsersErrorCode.USERS_PASSWORD_SAME_AS_CURRENT, Map.of());
    }

    /**
     * @param detail why the terms are rejected
     * @param currentVersion the version of the terms that has to be accepted
     * @return a 400 for terms that are not the current ones
     */
    public static ApiException termsVersionOutdated(String detail, String currentVersion) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_TERMS_VERSION_OUTDATED,
                TITLE_INVALID_REQUEST, detail)
                .param("currentVersion", currentVersion);
    }

    /**
     * @param detail why the account cannot be deactivated
     * @param role the role of the caller, who is also the target
     * @return a 400 for a staff member deactivating their own account
     */
    public static ApiException cannotDeactivateSelf(String detail, String role) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_CANNOT_DEACTIVATE_SELF,
                TITLE_INVALID_REQUEST, detail)
                .param(PARAM_ROLE, role);
    }

    /**
     * @param detail why the role cannot change
     * @param role the role of the caller, who is also the target
     * @return a 400 for a staff member changing their own role
     */
    public static ApiException cannotChangeOwnRole(String detail, String role) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_CANNOT_CHANGE_OWN_ROLE,
                TITLE_INVALID_REQUEST, detail)
                .param(PARAM_ROLE, role);
    }

    /**
     * @param detail why the session cannot be closed
     * @return a 400 for closing, remotely, the session the caller is using
     */
    public static ApiException cannotCloseCurrentSession(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_CANNOT_CLOSE_CURRENT_SESSION,
                TITLE_INVALID_REQUEST, detail);
    }

    /**
     * @param detail why the onboarding cannot close
     * @return a 400 for closing the onboarding before the tour is done
     */
    public static ApiException onboardingTourIncomplete(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_ONBOARDING_TOUR_INCOMPLETE,
                TITLE_INVALID_REQUEST, detail);
    }

    /**
     * @param detail why the request cannot be approved
     * @return a 400 for an e-mail whitelisted by a concurrent approval in the meantime
     */
    public static ApiException emailAlreadyWhitelisted(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_EMAIL_ALREADY_WHITELISTED,
                TITLE_INVALID_REQUEST, detail);
    }

    /**
     * @param detail why the request cannot be approved
     * @return a 400 for an e-mail that is already whitelisted under another role
     */
    public static ApiException emailWhitelistedUnderOtherRole(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_EMAIL_WHITELISTED_UNDER_OTHER_ROLE,
                TITLE_INVALID_REQUEST, detail);
    }

    /**
     * @param detail why the request cannot be resolved
     * @return a 400 for a whitelist request that was already approved or rejected
     */
    public static ApiException whitelistRequestAlreadyResolved(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_WHITELIST_REQUEST_ALREADY_RESOLVED,
                TITLE_INVALID_REQUEST, detail);
    }

    /** @return a controlled 400 for an expired whitelist request */
    public static ApiException whitelistRequestExpired() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_WHITELIST_REQUEST_EXPIRED,
                "Whitelist request expired", "The request has expired and cannot be approved or rejected.");
    }

    /**
     * Anti-enumeration: the detail NEVER tells "does not exist" from "wrong password".
     *
     * @return a 401 for a login attempt with a wrong username or password
     */
    public static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, UsersErrorCode.USERS_INVALID_CREDENTIALS,
                "Invalid credentials", "Wrong username or password.");
    }

    /**
     * The refresh token no longer works because the session ended: logout,
     * reuse detection or a revoked family. It is NOT "invalid credentials": the
     * person typed nothing wrong, and the frontend has to tell them to sign in
     * again.
     *
     * @return a 401 for a session that is no longer active
     */
    public static ApiException sessionClosed() {
        return new ApiException(HttpStatus.UNAUTHORIZED, UsersErrorCode.USERS_SESSION_CLOSED,
                "Session closed", "The session is no longer active. Sign in again.");
    }

    /**
     * Legacy error retained for clients that still understand the old
     * single-session contract. Concurrent-session flows use {@link #sessionClosed()}:
     * another login no longer displaces an existing session.
     *
     * @return a 401 for a legacy displaced-session response
     */
    @Deprecated(forRemoval = false)
    public static ApiException sessionSuperseded() {
        return new ApiException(HttpStatus.UNAUTHORIZED, UsersErrorCode.USERS_SESSION_SUPERSEDED,
                "Session superseded", "You signed in on another device.");
    }

    /**
     * A route that does not exist. Never a 401: a URL typo is not an expired session.
     *
     * @return a 404 for a route that does not exist
     */
    public static ApiException routeNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.ROUTE_NOT_FOUND,
                "Route not found", "The requested route does not exist.");
    }

    /**
     * Anti-enumeration: the same error for an expired link, an already used one
     * and one that never existed. The detail does not say which of the three
     * happened.
     *
     * @return a 400 for an invalid or expired link
     */
    public static ApiException invalidLink() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_LINK,
                "Invalid link", "The link is not valid or has expired. Request a new one.");
    }

    /**
     * Anti-enumeration: same error for a wrong code, an expired one, unknown e-mail.
     *
     * @return a 400 for an invalid or expired code
     */
    public static ApiException invalidCode() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_CODE,
                "Invalid code", "The code is wrong or has expired.");
    }

    /**
     * @param status the account status blocking the request
     * @return a 403 for an account pending validation
     */
    public static ApiException pendingAccount(AccountStatus status) {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.USERS_PENDING_ACCOUNT,
                "Account pending validation", "The account is not active.")
                .with("account_status", status.name());
    }

    /** @return a 403 for an account suspended by a platform operator */
    public static ApiException accountSuspended() {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.USERS_ACCOUNT_SUSPENDED,
                "Account suspended", "The account is suspended.");
    }

    /**
     * The one place that maps a blocking account state to its type. Callers still
     * decide which states they refuse.
     *
     * @param status an account status that may not continue
     * @return account-suspended for a suspension, pending-account for any other state
     */
    public static ApiException forAccountStatus(AccountStatus status) {
        return status == AccountStatus.SUSPENDED ? accountSuspended() : pendingAccount(status);
    }

    /** @return a 403 requiring a password change before continuing */
    public static ApiException passwordChangeRequired() {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.USERS_PASSWORD_CHANGE_REQUIRED,
                "Password change required", "You must change your password before continuing.");
    }

    /** @return a 403 requiring onboarding to be completed */
    public static ApiException onboardingPending() {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.USERS_ONBOARDING_PENDING,
                "Onboarding pending", "Complete the onboarding before continuing.");
    }

    /**
     * @param detail why the e-mail is not whitelisted
     * @return a 403 for an e-mail that is not whitelisted
     */
    public static ApiException emailNotWhitelisted(String detail) {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.USERS_EMAIL_NOT_WHITELISTED,
                "E-mail not whitelisted", detail);
    }

    /**
     * @param detail why the e-mail is not whitelisted
     * @param allowedDomains the e-mail domains that would have been accepted, reported sorted
     * @return a 403 for an e-mail outside the institutional domains
     */
    public static ApiException emailNotWhitelisted(String detail, Collection<String> allowedDomains) {
        return emailNotWhitelisted(detail).param("allowedDomains", allowedDomains.stream().sorted().toList());
    }

    /**
     * @return a 410 for a route that used to register staff without an invitation
     */
    public static ApiException endpointRemoved() {
        return new ApiException(HttpStatus.GONE, UsersErrorCode.USERS_ENDPOINT_REMOVED,
                "Endpoint removed", "Staff registration requires an invitation link.");
    }

    /** @return a 403 for an operation the caller is not allowed to perform */
    public static ApiException accessDenied() {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.FORBIDDEN,
                "Access denied", "You do not have permission for this operation.");
    }

    /** @return a 403 for a service call that carries no verified organization */
    public static ApiException organizationRequired() {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.ORGANIZATION_REQUIRED,
                "Organization required", "A signed X-Organization-Id header is required for this route.");
    }

    /** @param detail why the requested state conflicts with persisted data
     * @return a 409 for a write that conflicts with current data
     */
    public static ApiException conflict(String detail) {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.CONFLICT, "Conflict", detail);
    }

    /** @return a 409 for an operation that would leave the platform without an ADMIN */
    public static ApiException lastAdmin() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_LAST_ADMIN,
                "Last ADMIN", "The platform cannot be left without an active ADMIN.");
    }

    /** @return a 403 for a change that would give someone a permission the actor does not hold */
    public static ApiException permissionEscalation() {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.USERS_PERMISSION_ESCALATION,
                "Permission escalation", "You cannot grant permissions you do not hold.");
    }

    /** @return a 422 for a permission code that the catalogue does not declare */
    public static ApiException unknownPermission() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, UsersErrorCode.USERS_UNKNOWN_PERMISSION,
                "Unknown permission", "A permission is not in the catalogue.");
    }

    /** @return a 400 for a base pack edit that names a code the catalogue does not declare */
    public static ApiException unknownBasePackPermission() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_UNKNOWN_PERMISSION,
                "Unknown permission", "A permission is not in the catalogue.");
    }

    /** @return a 422 for a permission or pack the kind of account cannot hold */
    public static ApiException permissionWrongScope() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, UsersErrorCode.USERS_PERMISSION_WRONG_SCOPE,
                "Wrong permission scope", "This kind of account cannot hold that permission or pack.");
    }

    /** @return a 409 for a change that would leave an organization without an administrator */
    public static ApiException lastOrgAdmin() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_LAST_ORG_ADMIN,
                "Last administrator", "The organization cannot be left without an administrator.");
    }

    /** @return a 409 for a change that clashes with the current packs or assignments */
    public static ApiException permissionConflict() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_PERMISSION_CONFLICT,
                "Conflict", "The change clashes with the current packs or assignments.");
    }

    /** @return a 409 for a pack name already used by another live pack of its scope */
    public static ApiException permissionPackNameTaken() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_PERMISSION_PACK_NAME_TAKEN,
                "Pack name taken", "Another pack already has that name.");
    }

    /** @return a 409 for an organization name already used, flagged on the {@code name} field */
    public static ApiException organizationNameTaken() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_ORGANIZATION_NAME_TAKEN,
                "Organization name taken", "Another organization already has that name.")
                .withError("name", UsersErrorCode.USERS_ORGANIZATION_NAME_TAKEN, Map.of());
    }

    /** @return a 409 for an organization slug already used, flagged on the {@code slug} field */
    public static ApiException organizationSlugTaken() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_ORGANIZATION_SLUG_TAKEN,
                "Organization slug taken", "Another organization already has that slug.")
                .withError("slug", UsersErrorCode.USERS_ORGANIZATION_SLUG_TAKEN, Map.of());
    }

    /** @return a 409 for an e-mail already used by an active account */
    public static ApiException duplicateEmail() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_DUPLICATE_EMAIL,
                "Duplicate e-mail", "An active account with that e-mail already exists.");
    }

    /**
     * The address already has an account with the role the caller is trying to grant.
     * Distinct from {@link #duplicateEmail()}: that one means the whitelist (or a pending
     * request) already has the address, not that a person can already sign in.
     *
     * @return a 409 for an email that already belongs to an account with the requested role
     */
    public static ApiException alreadyRegistered() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_ALREADY_REGISTERED,
                "Already registered", "An account with that email is already registered.");
    }

    /**
     * Same as {@link #alreadyRegistered()}, but the existing account has another role.
     * {@code current_role} is the wire name (snake_case) so the client can name that role.
     *
     * @param currentRole the role the existing account already has
     * @return a 409 for an email that already belongs to an account with a different role
     */
    public static ApiException alreadyRegisteredAsOtherRole(String currentRole) {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_ALREADY_REGISTERED_OTHER_ROLE,
                "Already registered",
                "An account with that email is already registered with another role.")
                .with("current_role", currentRole);
    }

    /**
     * DEC-50: the legajo is unique regardless of the account state, so a
     * deactivated account keeps blocking it (unlike the e-mail, DEC-21).
     *
     * @return a 409 for a legajo already used by any account
     */
    public static ApiException duplicateLegajo() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_DUPLICATE_LEGAJO,
                "Duplicate legajo", "An account with that legajo already exists.");
    }

    /**
     * @param retryAfter how long the caller must wait before retrying
     * @return a 429 for a caller that exceeded an attempt limit
     */
    public static ApiException tooManyAttempts(Duration retryAfter) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, UsersErrorCode.USERS_TOO_MANY_ATTEMPTS,
                "Too many attempts", "Attempt limit exceeded. Try again later.")
                .with("retry_after_seconds", retryAfter.toSeconds());
    }

    /**
     * A data-subject-rights error (ARCO). One factory for the whole family:
     * the status is the one of the code, the title says what failed.
     *
     * @param errorCode one of the USERS_DATA_REQUEST_*, USERS_PRIVACY_* or USERS_RETENTION_* codes
     * @param shortTitle short, developer-facing summary
     * @param detail developer-facing detail
     * @param extraParams machine-readable context (for example {@code reason}), may be empty
     * @return the error with the status of {@code errorCode}
     */
    public static ApiException privacy(UsersErrorCode errorCode, String shortTitle, String detail,
                                       Map<String, Object> extraParams) {
        return new ApiException(errorCode.defaultStatus(), errorCode, shortTitle, detail).mergeParams(extraParams);
    }

    /** @return a 400 for a git hosting provider that is not supported */
    public static ApiException providerNotSupported() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_PROVIDER_NOT_SUPPORTED,
                "Provider not supported", "That git hosting provider is not available.");
    }

    /** @return a 400 for an invalid or expired OAuth link state */
    public static ApiException invalidLinkState() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_LINK_STATE,
                "Invalid link state", "The link state is not valid or has expired.");
    }

    /**
     * DEC-GL-16: never 401 — a crossed callback must not log the person out.
     *
     * @return a 409 for an authorization started by another session
     */
    public static ApiException linkUserMismatch() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_LINK_USER_MISMATCH,
                "Link user mismatch", "This authorization was started by another session.");
    }

    /**
     * DEC-GL-06: distinct from provider-account-taken. The message is in
     * Spanish on purpose: the owner asked for the link-conflict messages to be
     * readable without waiting for a front release (DEC-54).
     *
     * @param provider provider that already has an active link for this user
     * @return a 409 for a provider that is already linked to this user
     */
    public static ApiException providerAlreadyLinked(GitProvider provider) {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_PROVIDER_ALREADY_LINKED,
                "Cuenta ya vinculada",
                "Ya tenés una cuenta de " + providerLabel(provider)
                        + " vinculada a esta cuenta.")
                .param(PARAM_PROVIDER, provider.name());
    }

    /**
     * DEC-GL-06: distinct from provider-already-linked. Says the provider
     * account belongs to another platform account without naming it.
     *
     * @param provider provider of the externally owned account
     * @return a 409 for a provider account already linked to another user
     */
    public static ApiException providerAccountTaken(GitProvider provider) {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_PROVIDER_ACCOUNT_TAKEN,
                "Cuenta ya usada por otra cuenta",
                "Esa cuenta de " + providerLabel(provider)
                        + " ya está vinculada a otra cuenta.")
                .param(PARAM_PROVIDER, provider.name());
    }

    /**
     * DEC-54: the verified provider e-mail does not match the account e-mail,
     * so the link is refused. The raw addresses never leave the service: the
     * body carries masked values so the frontend can point at the right
     * mailbox without echoing the full address into its logs.
     *
     * @param provider provider that returned the identity
     * @param providerUsername username of the provider account being linked
     * @param providerEmail verified primary e-mail returned by the provider
     * @param accountEmail e-mail of the account performing the link
     * @return a 409 for a provider e-mail that does not match the account e-mail
     */
    public static ApiException emailMismatch(GitProvider provider, String providerUsername,
                                             String providerEmail, String accountEmail) {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_GITHUB_EMAIL_MISMATCH,
                "Correo de " + providerLabel(provider) + " no coincide",
                "El correo verificado de " + providerLabel(provider)
                        + " no coincide con el de tu cuenta. Corregilo en "
                        + providerLabel(provider) + " y volvé a intentar.")
                .with(PARAM_PROVIDER, provider.name())
                .with("provider_username", providerUsername)
                .with("provider_email", maskEmail(providerEmail))
                .with("account_email", maskEmail(accountEmail));
    }

    /**
     * Keeps the first character of the local part and the domain; a null or
     * blank address masks to an empty string. The result is safe to return and
     * to log by construction.
     *
     * @param email address to mask
     * @return the masked address, e.g. {@code r***@frc.utn.edu.ar}
     */
    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "";
        }
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        int at = normalized.indexOf('@');
        if (at <= 0) {
            return EMAIL_MASK;
        }
        return normalized.charAt(0) + EMAIL_MASK + normalized.substring(at);
    }

    private static String providerLabel(GitProvider provider) {
        return switch (provider) {
            case BITBUCKET -> "Bitbucket";
            case GITLAB -> "GitLab";
            case GITHUB -> "GitHub";
        };
    }

    /** @return a 404 for a trusted device that is unknown, foreign or expired (DEC-56) */
    public static ApiException trustedDeviceNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_TRUSTED_DEVICE_NOT_FOUND,
                "Trusted device not found", "There is no trusted device with that id.");
    }

    /** @return a 404 for a provider with no active link */
    public static ApiException providerNotLinked() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_PROVIDER_NOT_LINKED,
                "Provider not linked", "There is no active link for that provider.");
    }

    /**
     * @param provider the git hosting provider that did not answer
     * @return a 502 for a git hosting provider that did not respond
     */
    public static ApiException providerUnavailable(GitProvider provider) {
        return new ApiException(HttpStatus.BAD_GATEWAY, ErrorTypes.PROVIDER_UNAVAILABLE,
                UsersErrorCode.BAD_GATEWAY, "Provider unavailable", "The git hosting provider did not respond.")
                .param(PARAM_DEPENDENCY, provider.name().toLowerCase(Locale.ROOT));
    }

    /**
     * The provider responded, but with a username outside its own format rules.
     * A 502, not 400: the caller sent nothing wrong, the provider did.
     *
     * @return a 502 for a provider identity with an invalid username
     */
    public static ApiException providerInvalidIdentity() {
        return new ApiException(HttpStatus.BAD_GATEWAY, UsersErrorCode.USERS_PROVIDER_INVALID_IDENTITY,
                "Provider invalid identity", "The git hosting provider returned an invalid username.");
    }

    /** @return a 502 when GitHub has no primary verified email for author attribution */
    public static ApiException githubEmailUnavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY, UsersErrorCode.USERS_GITHUB_EMAIL_UNAVAILABLE,
                "Correo de GitHub no disponible", "GitHub no devolvió un correo principal verificado.")
                .param(PARAM_PROVIDER, GitProvider.GITHUB.name());
    }

    /** @return a 502 when the user has not granted the GitHub email permission */
    public static ApiException githubEmailPermissionRequired() {
        return new ApiException(HttpStatus.BAD_GATEWAY, UsersErrorCode.USERS_GITHUB_EMAIL_PERMISSION_REQUIRED,
                "Se requiere permiso de correo de GitHub", "Autoriza el acceso al correo de GitHub y vuelve a vincular la cuenta.")
                .param(PARAM_PROVIDER, GitProvider.GITHUB.name());
    }

    /**
     * @param detail why the avatar is rejected
     * @return a 400 for an avatar with a disallowed content type or size
     */
    public static ApiException invalidAvatar(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_AVATAR,
                "Invalid avatar", detail);
    }

    /**
     * @param detail why the avatar is rejected
     * @param rejection the reason, with the limits that apply
     * @return a 400 for an avatar with a disallowed content type, size or content
     */
    public static ApiException invalidAvatar(String detail, MediaRejection rejection) {
        return invalidAvatar(detail).mergeParams(rejection.params());
    }

    /** @return a 400 for an avatar object that is not in the storage */
    public static ApiException avatarNotUploaded() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_AVATAR_NOT_UPLOADED,
                "Avatar not uploaded", "No uploaded avatar was found for that key.");
    }

    /** @return a 409 for an avatar change that lost to a concurrent one */
    public static ApiException avatarConflict() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_AVATAR_CONFLICT,
                "Avatar conflict", "Another avatar change was saved first. Reload and try again.");
    }

    /** @return a 409 for a platform-setting change that lost to a concurrent one */
    public static ApiException settingChangeConflict() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.CONFLICT,
                "Setting conflict", "Another change to this setting was saved first. Reload and try again.");
    }

    /**
     * @param detail why the banner is rejected
     * @return a 400 for a banner with a disallowed content type, size or content
     */
    public static ApiException invalidBanner(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_BANNER,
                "Invalid banner", detail);
    }

    /**
     * @param detail why the banner is rejected
     * @param rejection the reason, with the limits that apply
     * @return a 400 for a banner with a disallowed content type, size or content
     */
    public static ApiException invalidBanner(String detail, MediaRejection rejection) {
        return invalidBanner(detail).mergeParams(rejection.params());
    }

    /** @return a 404 for a banner object that is not in the storage */
    public static ApiException bannerNotUploaded() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_BANNER_NOT_UPLOADED,
                "Banner not uploaded", "No uploaded banner was found for that key.");
    }

    /** @return a 409 for a banner change that lost to a concurrent one */
    public static ApiException bannerConflict() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_BANNER_CONFLICT,
                "Banner conflict", "Another banner change was saved first. Reload and try again.");
    }

    /**
     * @param detail why the logo is rejected
     * @return a 400 for an organization logo with a disallowed content type, size or content
     */
    public static ApiException invalidLogo(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_LOGO,
                "Invalid logo", detail);
    }

    /**
     * @param detail why the logo is rejected
     * @param rejection the reason, with the limits that apply
     * @return a 400 for an organization logo with a disallowed content type, size or content
     */
    public static ApiException invalidLogo(String detail, MediaRejection rejection) {
        return invalidLogo(detail).mergeParams(rejection.params());
    }

    /** @return a 400 for an organization logo object that is not in the storage */
    public static ApiException logoNotUploaded() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_LOGO_NOT_UPLOADED,
                "Logo not uploaded", "No uploaded logo was found for that key.");
    }

    /** @return a 503 for an object storage that is not configured or did not respond */
    public static ApiException storageUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorTypes.STORAGE_UNAVAILABLE,
                UsersErrorCode.SERVICE_UNAVAILABLE,
                "Storage unavailable", "The object storage is not available. Try again later.")
                .param(PARAM_DEPENDENCY, "storage");
    }

    /** @return a 503 when Backoffice cannot supply a fresh or recent domain policy */
    public static ApiException backofficeUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, UsersErrorCode.SERVICE_UNAVAILABLE,
                "Backoffice unavailable", "The organization email policy is temporarily unavailable.")
                .param(PARAM_DEPENDENCY, "backoffice");
    }

    /**
     * @param detail what is wrong with the asset
     * @return a 400 for an asset type, size or content that is not allowed
     */
    public static ApiException invalidAsset(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_ASSET,
                "Invalid asset", detail);
    }

    /**
     * @param detail what is wrong with the asset
     * @param rejection the reason, with the limits that apply
     * @return a 400 for an asset type, size or content that is not allowed
     */
    public static ApiException invalidAsset(String detail, MediaRejection rejection) {
        return invalidAsset(detail).mergeParams(rejection.params());
    }

    /** @return a 400 for an asset object that is not in the storage */
    public static ApiException assetNotUploaded() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_ASSET_NOT_UPLOADED,
                "Asset not uploaded", "No uploaded asset was found for that key.");
    }

    /** @return a 404 for a user id with no non-deleted account */
    public static ApiException userNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_USER_NOT_FOUND,
                "Not Found", "user not found");
    }

    /** @return a 404 for a hash that has no asset */
    public static ApiException assetNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_ASSET_NOT_FOUND,
                "Asset not found", "No asset exists for that hash.");
    }

    /**
     * @param retryAfter how long the caller should wait before retrying
     * @return a 429 for a confirm that found every processing slot taken
     */
    public static ApiException assetBusy(Duration retryAfter) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, UsersErrorCode.USERS_ASSET_BUSY,
                "Asset processing is busy", "Asset processing is saturated; retry shortly.")
                .with("retry_after_seconds", retryAfter.toSeconds());
    }

    /** @return a 507 for a write refused by an exhausted bucket quota */
    public static ApiException storageQuotaExceeded() {
        return new ApiException(HttpStatus.INSUFFICIENT_STORAGE, UsersErrorCode.USERS_STORAGE_QUOTA_EXCEEDED,
                "Storage quota exceeded", "The asset storage is full.");
    }

    /**
     * Anti-enumeration: the same 404 for an unknown, expired, already used or
     * revoked invitation link. The detail never says which of the four it is.
     *
     * @return a 404 for an unusable invitation link
     */
    public static ApiException invalidInvitation() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_INVALID_INVITATION,
                "Invalid invitation", "The invitation is not valid, has expired or was already used.");
    }

    /**
     * @return a 409 for an invitation that exhausted its wrong-code budget
     */
    public static ApiException invitationLocked() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_INVITATION_LOCKED,
                "Invitation locked", "Too many wrong course codes. The invitation is no longer usable.");
    }

    /**
     * @return a 409 for an invitation whose inviter lost the authority it needed, or whose pack is gone
     */
    public static ApiException invitationNoLongerValid() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_INVITATION_NO_LONGER_VALID,
                "Invitation no longer valid",
                "This invitation can no longer be completed. Ask the person who invited you for a new one.");
    }

    /**
     * Courses answered 429/5xx/timeout: the request is retryable and no
     * attempt or token was consumed.
     *
     * @return a 503 for a roster check that could not be answered
     */
    public static ApiException courseUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorTypes.COURSE_UNAVAILABLE,
                UsersErrorCode.SERVICE_UNAVAILABLE,
                "Course service unavailable", "The course service did not answer. Try again later.")
                .param(PARAM_DEPENDENCY, "courses");
    }

    /** @return a 409 when another active account already stores that backup address */
    public static ApiException secondaryEmailTaken() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_SECONDARY_EMAIL_TAKEN,
                "Secondary email taken", "That email is already a secondary address of another account.");
    }

    /** @return a 400 when the address is missing */
    public static ApiException institutionalEmail() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INSTITUTIONAL_EMAIL,
                "Missing email", "An email address is required.");
    }

    /** @return a 400 when the backup address is the account main email */
    public static ApiException sameAsMainEmail() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_SAME_AS_MAIN_EMAIL,
                "Same as main email", "The address must be different from the account's main email.");
    }

    /** @return a 409 when resend is asked and the backup is already verified */
    public static ApiException secondaryAlreadyVerified() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_SECONDARY_ALREADY_VERIFIED,
                "Secondary email already verified", "That secondary email is already verified.");
    }

    /** @return a 404 when no backup address is stored */
    public static ApiException secondaryNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_SECONDARY_NOT_FOUND,
                "Secondary email not found", "There is no secondary email on this account.");
    }

    /** @return a 400 when the confirm address is not the one waiting for the code */
    public static ApiException pendingMismatch() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_PENDING_MISMATCH,
                "Pending email mismatch", "The email does not match the one that was requested.");
    }

    /** @return a 409 when the backup mailbox is not verified yet */
    public static ApiException secondaryNotVerified() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_SECONDARY_NOT_VERIFIED,
                "Secondary email not verified", "There is no verified secondary email.");
    }

    /** @return a 409 when the account already has TOTP active */
    public static ApiException totpAlreadyActive() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TOTP_ALREADY_ACTIVE,
                "TOTP already active", "This account already uses an authenticator app.");
    }

    /** @return a 409 when the account does not have TOTP active */
    public static ApiException totpNotActive() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TOTP_NOT_ACTIVE,
                "TOTP not active", "This account does not use an authenticator app.");
    }

    /** @return a 409 when two changes to the same enrolment raced and this one lost */
    public static ApiException totpSetupConflict() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TOTP_SETUP_CONFLICT,
                "TOTP change in progress", "Another change to the authenticator app of this account is in progress. Try again.");
    }

    /**
     * A wrong password on a signed-in action. It is a 400 and not a 401 on purpose: a 401 sends
     * the person to the login screen, and this one is not about the session.
     *
     * @return a 400 for the wrong current password
     */
    public static ApiException invalidPassword() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_PASSWORD,
                "Invalid password", "The password is wrong.");
    }

    /** @return a 409 when a code was confirmed but no setup is pending */
    public static ApiException totpSetupRequired() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TOTP_SETUP_REQUIRED,
                "TOTP setup required", "Start the setup before confirming a code.");
    }

    /** @return a 409 when replacing the backup address was not accepted */
    public static ApiException replacementRequired() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_REPLACEMENT_REQUIRED,
                "Replacement required", "The current backup email would be replaced. Accept the replacement to continue.");
    }

    /** @return a 409 when unlinking Google was not accepted */
    public static ApiException googleUnlinkRequired() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_GOOGLE_UNLINK_REQUIRED,
                "Google unlink required", "Saving this address unlinks the Google account. Accept to continue.");
    }

    /** @return a 409 when the account already has a Google account linked */
    public static ApiException googleAlreadyLinked() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_GOOGLE_ALREADY_LINKED,
                "Google already linked", "This account already has a Google account linked.");
    }

    /** @return a 409 when the Google account belongs to another active account */
    public static ApiException googleSubjectTaken() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_GOOGLE_SUBJECT_TAKEN,
                "Google account taken", "That Google account is linked to another account.");
    }

    /** @return a 400 when the Google token does not verify */
    public static ApiException invalidGoogleCredential() {
        return new ApiException(HttpStatus.BAD_REQUEST, UsersErrorCode.USERS_INVALID_GOOGLE_CREDENTIAL,
                "Invalid Google credential", "The Google credential could not be validated.");
    }

    /**
     * A sign-in with a Google account that no active account has linked. It never
     * says whose address it is and never looks the account up by address.
     *
     * @return a 401
     */
    public static ApiException googleNotLinked() {
        return new ApiException(HttpStatus.UNAUTHORIZED, UsersErrorCode.USERS_GOOGLE_NOT_LINKED,
                "Google account not linked",
                "Sign in with your institutional email and link Google from your profile.");
    }

    /** @return a 404 when there is no linked Google account to remove */
    public static ApiException googleLinkNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_GOOGLE_NOT_LINKED,
                "Google account not linked", "This account has no Google account linked.");
    }

    /** @return a 409 when Google's new address cannot be the backup */
    public static ApiException googleEmailUnusable() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_GOOGLE_EMAIL_UNUSABLE,
                "Google email unusable",
                "Google reports an address that cannot be used. Unlink Google and link it again later.");
    }

    /** @return a 503 when Google sign-in is not configured */
    public static ApiException googleUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorTypes.GOOGLE_UNAVAILABLE,
                UsersErrorCode.SERVICE_UNAVAILABLE,
                "Google sign-in unavailable", "Google sign-in is not available right now.")
                .param(PARAM_DEPENDENCY, "google");
    }

    /**
     * DEC-T05: scenario 7a.
     *
     * @param nextAllowedDate earliest instant a new version may be published
     * @return a 409 for publishing before the configured cooldown elapsed
     */
    public static ApiException termsCooldownNotElapsed(java.time.Instant nextAllowedDate) {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TERMS_COOLDOWN_NOT_ELAPSED,
                "Cooldown not elapsed", "The configured cooldown between published versions has not elapsed.")
                .with("next_allowed_date", nextAllowedDate.toString());
    }

    /** @return a 409 for scheduling a version while another is already SCHEDULED (scenario 7c) */
    public static ApiException termsVersionAlreadyScheduled() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TERMS_VERSION_ALREADY_SCHEDULED,
                "Terms version already scheduled",
                "Another version is already scheduled. Cancel it or wait for it to activate.");
    }

    /** @return a 409 for deleting a terms version that is not a DRAFT (DEC-T14) */
    public static ApiException termsVersionNotDeletable() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TERMS_VERSION_NOT_DELETABLE,
                "Terms version not deletable",
                "Only a draft that was never scheduled can be deleted.");
    }

    /** @return a 403 for a request blocked by the TERMS gate (section 6 of the API contract) */
    public static ApiException termsPending() {
        return new ApiException(HttpStatus.FORBIDDEN, UsersErrorCode.USERS_TERMS_PENDING,
                "Terms pending", "The current Terms and Conditions must be accepted before continuing.");
    }

    /** @return a 404 when no live terms version matches the given id or versionCode */
    public static ApiException termsVersionNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, UsersErrorCode.USERS_TERMS_VERSION_NOT_FOUND,
                "Terms version not found", "No live terms version matches the given identifier.");
    }

    /** @return a 409 for scheduling a version that is not a DRAFT */
    public static ApiException termsVersionNotDraft() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TERMS_VERSION_NOT_DRAFT,
                "Terms version not a draft", "Only a draft can be scheduled.");
    }

    /** @return a 409 for cancelling the schedule of a version that is not SCHEDULED */
    public static ApiException termsVersionNotScheduled() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TERMS_VERSION_NOT_SCHEDULED,
                "Terms version not scheduled", "Only a scheduled version's schedule can be cancelled.");
    }

    /**
     * A draft's own code is fixed at creation time, but the platform keeps moving: a
     * <em>different</em> draft may have been scheduled and activated since, so the version
     * that looked valid when this one was created can still be behind the one now live.
     *
     * @param activeVersionCode the currently ACTIVE version's code
     * @return a 409 for scheduling a draft whose code is not higher than the active version's
     */
    public static ApiException termsVersionCodeRegressive(String activeVersionCode) {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TERMS_VERSION_CODE_REGRESSIVE,
                "Terms version code regressive",
                "This draft's version code is not higher than the currently active version ("
                        + activeVersionCode + ").")
                .with("active_version_code", activeVersionCode);
    }

    /** @return a 409 for accepting a DRAFT or RETIRED version: only ACTIVE/SCHEDULED can be accepted */
    public static ApiException termsVersionNotAcceptable() {
        return new ApiException(HttpStatus.CONFLICT, UsersErrorCode.USERS_TERMS_VERSION_NOT_ACCEPTABLE,
                "Terms version not acceptable", "Only an ACTIVE or SCHEDULED version can be accepted.");
    }

    /** @return the HTTP status to report */
    public HttpStatus getStatus() {
        return status;
    }

    /** @return the RFC 9457 problem type URI */
    public URI getType() {
        return type;
    }

    /** @return the short, developer-facing summary */
    public String getTitle() {
        return title;
    }

    /** @return the stable, front-facing identifier of the error */
    public UsersErrorCode getCode() {
        return code;
    }

    /** @return extra fields merged into the JSON error body */
    public Map<String, Object> getExtras() {
        return extras;
    }

    /** @return the named variables of the message, in camelCase */
    public Map<String, Object> getParams() {
        return params;
    }

    /** @return the {@code errors[]} items, one per invalid input field; empty for a business rule */
    public List<Map<String, Object>> getErrors() {
        return errors;
    }
}
