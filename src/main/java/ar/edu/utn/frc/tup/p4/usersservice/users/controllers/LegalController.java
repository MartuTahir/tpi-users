package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AcceptTermsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.DismissCancelledTermsNoticeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.DismissTermsNoticeRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MyTermsHistoryEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MyTermsHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsContentResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsHistoryEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Terms and conditions: public reading (DEC-T11/T14) and the caller's own
 * acceptance (DEC-T01/T10). Deliberately one file, like the plan groups them:
 * the public endpoints need no token, the {@code /me/terms/*} ones do.
 */
@Tag(name = "Legal", description = "Terms and conditions: public reading, and the caller's own acceptance.")
@RestController
@SuppressWarnings("PMD.CommentSize")
public class LegalController {

    /** Default locale when the caller does not pass one. */
    private static final String DEFAULT_LOCALE = "es";

    /** Default number of entries per history page. */
    private static final String DEFAULT_PAGE_SIZE = "10";

    /** Successful response code shared by read operations. */
    private static final String OK = "200";

    /** Successful response code shared by every {@code /me/terms/*} write. */
    private static final String NO_CONTENT = "204";

    /** Validation-error response code shared by several endpoints below. */
    private static final String BAD_REQUEST = "400";

    /** Authorization expression shared by every {@code /me/terms/*} endpoint. */
    private static final String PERSON_ONLY = "principal.isPerson()";

    /** Reads and resolves terms versions. */
    private final TermsVersionService termsVersions;

    /** Performs the caller's own accept/dismiss/revoke and reads their history. */
    private final UserService users;

    /**
     * @param termsVersionService reads and resolves terms versions
     * @param userService performs the caller's own accept/dismiss/revoke
     */
    public LegalController(TermsVersionService termsVersionService, UserService userService) {
        this.termsVersions = termsVersionService;
        this.users = userService;
    }

    /**
     * The current ACTIVE version, resolved to one locale, plus the next
     * SCHEDULED one if any (DEC-T11). Public: it must be readable before
     * having an account.
     *
     * @param locale the locale to resolve content in
     * @return the current terms
     */
    @Operation(summary = "Current terms and conditions")
    @ApiResponse(responseCode = OK, description = "The ACTIVE version, resolved to `locale`.")
    @GetMapping("${app.api.public-path}/legal/terms")
    public TermsResponse currentTerms(@RequestParam(defaultValue = DEFAULT_LOCALE) String locale) {
        TermsVersion active = termsVersions.getActiveVersion().orElseThrow(ApiException::termsVersionNotFound);
        return toResponse(active, locale);
    }

    /**
     * One specific version by its public identifier, resolved to one locale.
     *
     * @param versionCode the version to read
     * @param locale the locale to resolve content in
     * @return that version's content
     */
    @Operation(summary = "A specific terms version")
    @ApiResponse(responseCode = OK, description = "The matching version, resolved to `locale`.")
    @ApiResponse(responseCode = "404", description = "`type`: `terms-version-not-found`.")
    @GetMapping("${app.api.public-path}/legal/terms/{version_code}")
    public TermsResponse specificTerms(@PathVariable("version_code") String versionCode,
                                       @RequestParam(defaultValue = DEFAULT_LOCALE) String locale) {
        TermsVersion version = termsVersions.requireReadableByVersionCode(versionCode);
        return toResponse(version, locale);
    }

    /**
     * DEC-T14 - every RETIRED version, newest first, never missing one.
     *
     * @param locale the locale to resolve the change summary in
     * @param page zero-based page index
     * @param size page size
     * @return the requested page of retired versions
     */
    @Operation(summary = "Public terms history (RETIRED versions)")
    @ApiResponse(responseCode = OK, description = "Page of RETIRED versions, newest first.")
    @GetMapping("${app.api.public-path}/legal/terms/history")
    public TermsHistoryPageResponse history(@RequestParam(defaultValue = DEFAULT_LOCALE) String locale,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        Page<TermsVersion> result = termsVersions.retiredHistory(PageRequest.of(page, size));
        var content = result.getContent().stream()
                .map(v -> new TermsHistoryEntryResponse(v.getVersionCode(), v.getStatus(), v.getEffectiveFrom(),
                        v.getRetiredAt(), termsVersions.resolveSummary(v.getId(), locale)))
                .toList();
        return new TermsHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    /**
     * The caller's own ACCEPTED/REVOKED history (DEC-T13/T14). Exempt from
     * every gate: it is informative, not something a pending gate should hide.
     *
     * @param p the authenticated caller
     * @param page zero-based page index
     * @param size page size
     * @return the requested page of the caller's own events
     */
    @Operation(summary = "My terms-acceptance history")
    @ApiResponse(responseCode = OK, description = "Page of the caller's own ACCEPTED/REVOKED events.")
    @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @PreAuthorize(PERSON_ONLY)
    @GetMapping("${app.api.private-path}/me/terms/history")
    public MyTermsHistoryPageResponse myHistory(@AuthenticationPrincipal GatewayPrincipal p,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        Page<TermsAcceptance> result = users.myTermsHistory(p.id(), PageRequest.of(page, size));
        var content = result.getContent().stream()
                .map(a -> new MyTermsHistoryEntryResponse(a.getVersionCode(), a.getEventType(), a.getOccurredAt()))
                .toList();
        return new MyTermsHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    /**
     * Accepts a terms version: through the gate, a re-acceptance after a
     * non-blocking notice, or any time from the profile. Exempt from every
     * gate - this is a TERMS-gate exit point, and the same request may also
     * be a bootstrapped admin's first action (DEC-T08, both gates pending).
     *
     * @param p the authenticated caller
     * @param r the version being accepted
     */
    @Operation(summary = "Accepts a terms version")
    @ApiResponse(responseCode = NO_CONTENT, description = "Accepted.")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `validation`. Not the live version.")
    @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @PreAuthorize(PERSON_ONLY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("${app.api.private-path}/me/terms/accept")
    public void accept(@AuthenticationPrincipal GatewayPrincipal p, @Valid @RequestBody AcceptTermsRequest r) {
        users.acceptTerms(p.id(), r.termsVersion());
    }

    /**
     * Records the non-blocking "entendido" for a version's notice: the current
     * ACTIVE one by default (DEC-T15, scenario 4a), or the upcoming SCHEDULED
     * one when its own code is passed, so that informational notice does not
     * keep nagging once the caller has acknowledged it.
     *
     * @param p the authenticated caller
     * @param r optional body naming the version seen; empty/no body means the ACTIVE one
     */
    @Operation(summary = "Dismisses the newer-terms notice")
    @ApiResponse(responseCode = NO_CONTENT, description = "Recorded.")
    @ApiResponse(responseCode = "404", description = "`type`: `terms-version-not-found` (unknown versionCode).")
    @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @PreAuthorize(PERSON_ONLY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("${app.api.private-path}/me/terms/dismiss-notice")
    public void dismissNotice(@AuthenticationPrincipal GatewayPrincipal p,
                              @RequestBody(required = false) DismissTermsNoticeRequest r) {
        users.dismissTermsNotice(p.id(), r == null ? null : r.versionCode());
    }

    /**
     * Records the "entendido" for a cancelled launch's notice (DEC-T24), so
     * it stops showing once acknowledged.
     *
     * @param p the authenticated caller
     * @param r the cancelled version seen
     */
    @Operation(summary = "Dismisses the cancelled-launch notice")
    @ApiResponse(responseCode = NO_CONTENT, description = "Recorded.")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `validation`. `version_code` is blank or too long; or no body.")
    @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @PreAuthorize(PERSON_ONLY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("${app.api.private-path}/me/terms/dismiss-cancelled-notice")
    public void dismissCancelledNotice(@AuthenticationPrincipal GatewayPrincipal p,
                                       @Valid @RequestBody DismissCancelledTermsNoticeRequest r) {
        users.dismissCancelledNotice(p.id(), r.versionCode());
    }

    /**
     * Leaves the trace of a person declining the terms at the gate. Declining itself is ending the
     * session, which the client does; this is only so admins can tell who said no.
     *
     * @param p the authenticated caller
     */
    @Operation(summary = "Records that I declined the terms")
    @ApiResponse(responseCode = NO_CONTENT, description = "Recorded.")
    @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @PreAuthorize(PERSON_ONLY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("${app.api.private-path}/me/terms/reject")
    public void reject(@AuthenticationPrincipal GatewayPrincipal p) {
        users.rejectTerms(p.id());
    }

    /**
     * Voluntarily withdraws the caller's acceptance and ends their session
     * immediately (DEC-T10).
     *
     * @param p the authenticated caller
     */
    @Operation(summary = "Revokes my terms acceptance")
    @ApiResponse(responseCode = NO_CONTENT, description = "Revoked; the session is closed.")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `validation`. Nothing to revoke.")
    @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @PreAuthorize(PERSON_ONLY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("${app.api.private-path}/me/terms/revoke")
    public void revoke(@AuthenticationPrincipal GatewayPrincipal p) {
        users.revokeTerms(p.id());
    }

    /**
     * Withdraws an early acceptance of a still-SCHEDULED version (DEC-T01).
     * Unlike {@link #revoke}, this never ends the session: the ACTIVE
     * version's acceptance is never touched by a pre-acceptance in the
     * first place, so there is nothing for the gate to re-check.
     *
     * @param p the authenticated caller
     */
    @Operation(summary = "Withdraws my early acceptance of the upcoming terms version")
    @ApiResponse(responseCode = NO_CONTENT, description = "Withdrawn; the session keeps going.")
    @ApiResponse(responseCode = BAD_REQUEST, description = "`type`: `validation`. Nothing to withdraw.")
    @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
                      SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @PreAuthorize(PERSON_ONLY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("${app.api.private-path}/me/terms/withdraw-pre-acceptance")
    public void withdrawPreAcceptance(@AuthenticationPrincipal GatewayPrincipal p) {
        users.withdrawPreAcceptance(p.id());
    }

    private TermsResponse toResponse(TermsVersion version, String locale) {
        var sections = termsVersions.resolveSections(version.getId(), locale);
        String summary = termsVersions.resolveSummary(version.getId(), locale);
        TermsContentResponse upcoming = termsVersions.getScheduledVersion()
                .map(s -> new TermsContentResponse(s.getVersionCode(), s.getEffectiveFrom(), s.getEnforcementDate(),
                        termsVersions.resolveSummary(s.getId(), locale), termsVersions.resolveSections(s.getId(), locale)))
                .orElse(null);
        return new TermsResponse(version.getVersionCode(), version.getEffectiveFrom(), version.getEnforcementDate(),
                summary, sections, upcoming);
    }
}
