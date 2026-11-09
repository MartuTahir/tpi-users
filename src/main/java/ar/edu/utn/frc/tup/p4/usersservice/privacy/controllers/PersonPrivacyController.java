package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ActionBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.CreateRequestBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.DataRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.OverviewResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TemplateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.evidence.EvidenceService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.rectification.RectificationService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestViews;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.RequesterType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.PrivacyProfileService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionTemplateService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.DataRequestAccessGuard;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * "My data and privacy": a person files and follows their own data-rights
 * requests. No permission is needed to ask for one's own rights; each action
 * needs the password and a fresh second-factor code, and the rights can be
 * exercised even before the terms were accepted.
 */
// Javadoc keeps one line per @param.
@SuppressWarnings({"PMD.CommentSize", "PMD.CouplingBetweenObjects"})
@RestController
@RequestMapping("${app.api.private-path}/me")
@Tag(name = "Privacy: my data")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class PersonPrivacyController {

    /** Only people use these endpoints. */
    private static final String PERSON = "principal.isPerson()";

    /** Default page size. */
    private static final int PAGE_SIZE = 20;

    /** Largest page. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Lifecycle. */
    private final DataRequestService lifecycle;

    /** Who may see what. */
    private final DataRequestAccessGuard guard;

    /** Response bodies. */
    private final DataRequestViews views;

    /** Stored requests. */
    private final DataRequestRepository requests;

    /** Double confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Retention terms. */
    private final RetentionTemplateService templates;

    /** Privacy profile. */
    private final PrivacyProfileService profiles;

    /** Evidence files. */
    private final EvidenceService evidence;

    /** Rectification items. */
    private final RectificationService rectifications;

    /**
     * @param lifecycleService lifecycle
     * @param accessGuard      who may see what
     * @param viewBuilder      response bodies
     * @param repository       stored requests
     * @param strong           double confirmation
     * @param templateService  retention terms
     * @param profileService   privacy profile
     * @param rectificationService rectification items
     * @param evidenceService evidence files
     */
    public PersonPrivacyController(DataRequestService lifecycleService,
                                   DataRequestAccessGuard accessGuard, DataRequestViews viewBuilder,
                                   DataRequestRepository repository,
                                   PrivacyStrongConfirmation strong,
                                   RetentionTemplateService templateService,
                                   PrivacyProfileService profileService,
                                   RectificationService rectificationService, EvidenceService evidenceService) {
        this.evidence = evidenceService;
        this.lifecycle = lifecycleService;
        this.guard = accessGuard;
        this.views = viewBuilder;
        this.requests = repository;
        this.confirmation = strong;
        this.templates = templateService;
        this.profiles = profileService;
        this.rectifications = rectificationService;
    }

    /**
     * @param principal the person
     * @param body      what to request, with the strong confirmation
     * @param language  Accept-Language: the language of the notices
     * @return the filed request
     */
    @PostMapping("/data-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "File a data-rights request for myself",
            description = "Needs the password and a fresh second-factor code. Reason is required for "
                    + "ERASURE and OBJECTION. A person has at most five requests per 24 hours and one "
                    + "open request per type.")
    public DataRequestResponse create(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @Valid @RequestBody CreateRequestBody body,
                                      @RequestHeader(value = "Accept-Language", required = false)
                                      String language) {
        DataRequestType type = PrivacyCallers.parse(DataRequestType.class, body.type(), "type", null);
        if (type == null) {
            throw ApiException.validation("type is required");
        }
        boolean isRectification = type == DataRequestType.RECTIFICATION || type == DataRequestType.UPDATE;
        if (isRectification && (body.items() == null || body.items().isEmpty())) {
            throw ApiException.validation("A rectification needs at least one item.");
        }
        boolean needsReason = type == DataRequestType.ERASURE || type == DataRequestType.OBJECTION;
        if (needsReason && (body.reason() == null || body.reason().isBlank())) {
            throw ApiException.validation("A reason is required for this type of request.");
        }
        List<UUID> evidenceIds = EvidenceService.idsOf(body.evidenceIds(), body.items());
        evidence.requireUsable(evidenceIds, principal.id());
        confirmation.require(principal.id(), PrivacyScope.key(principal.organizationId()),
                PrivacyCallers.confirmation(body.confirmation()), null);
        DataRequest created = lifecycle.create(new DataRequestService.Create(principal.id(),
                principal.id(), type,
                PrivacyCallers.parse(RequesterType.class, body.requesterType(), "requester_type",
                        RequesterType.SELF), DataRequestService.CHANNEL_PROFILE, null,
                PrivacyCallers.parse(ResponseChannel.class, body.responseChannel(), "response_channel",
                        ResponseChannel.SCREEN).name(), PrivacyCallers.locale(language),
                type == DataRequestType.ACCESS ? null : PrivacyCallers.joinKeys(body.scopeDataKeys()),
                body.reason(), null));
        if (isRectification) {
            rectifications.record(created, body.items());
        }
        evidence.attach(evidenceIds, created);
        return views.of(created, true);
    }

    /**
     * @param principal the person
     * @param page      zero-based page
     * @param size      page size
     * @return their requests, newest first
     */
    @GetMapping("/data-requests/paged")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "My requests")
    public CollectionPageResponse<DataRequestResponse> mine(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        List<DataRequest> all = requests.ofUser(principal.id());
        int pageSize = size <= 0 ? PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        int from = Math.min(Math.max(page, 0) * pageSize, all.size());
        List<DataRequestResponse> content = all.subList(from, Math.min(from + pageSize, all.size()))
                .stream().map(r -> views.of(r, false)).toList();
        return new CollectionPageResponse<>(content, Math.max(page, 0), pageSize, all.size(),
                (int) Math.ceil(all.size() / (double) pageSize));
    }

    /**
     * @param principal the person
     * @param id        the request
     * @return one of their requests with what happened to it (roles, never admin names)
     */
    @GetMapping("/data-requests/{id}")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "One of my requests, with its timeline")
    public DataRequestResponse one(@AuthenticationPrincipal GatewayPrincipal principal,
                                   @PathVariable UUID id) {
        return views.of(guard.ofPerson(principal.id(), id), true);
    }

    /**
     * Desisting is only for the person: an admin rejects, never cancels.
     *
     * @param principal the person
     * @param id        the request
     * @param body      the strong confirmation
     * @return the cancelled request
     */
    @PostMapping("/data-requests/{id}/cancel")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Desist from one of my requests")
    public DataRequestResponse cancel(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        DataRequest request = guard.ofPerson(principal.id(), id);
        confirmation.require(principal.id(), PrivacyScope.key(principal.organizationId()),
                PrivacyCallers.confirmation(body.confirmation()), null);
        return views.of(lifecycle.desist(request, principal.id()), true);
    }

    /**
     * @param principal the person
     * @return the legend of their institution, open requests and published terms
     */
    @GetMapping("/privacy/overview")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Legend, open requests and retention terms of my institution")
    public OverviewResponse overview(@AuthenticationPrincipal GatewayPrincipal principal) {
        String scope = PrivacyScope.key(principal.organizationId());
        ProfileResponse profile = profiles.get(scope);
        int open = (int) requests.ofUser(principal.id()).stream()
                .filter(r -> !r.status().isTerminal()).count();
        return new OverviewResponse(profile, PrivacyProfileService.aaipStatus(profile), open,
                templates.current(scope).terms());
    }

    /**
     * @param principal the person
     * @return the retention terms their institution applies
     */
    @GetMapping("/privacy/retention-terms")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Retention terms of my institution")
    public TemplateResponse terms(@AuthenticationPrincipal GatewayPrincipal principal) {
        return templates.current(PrivacyScope.key(principal.organizationId()));
    }

    /** How the person wants the answer. */
    enum ResponseChannel {
        /** Download in the platform. */
        SCREEN,
        /** E-mail with a link that requires signing in. */
        EMAIL,
        /** Delivered by the admin through the institutional channel. */
        OFFICIAL_CHANNEL
    }
}
