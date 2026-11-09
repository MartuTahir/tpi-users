package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.AiConsentBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.AiConsentResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ObjectionBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ObjectionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.objections.ObjectionService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Objections and AI consent of a person, applied at once. */
@RestController
@RequestMapping("${app.api.private-path}/me/privacy")
@Tag(name = "Privacy: person")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class PersonObjectionController {

    /** Only a person, never a service identity. */
    private static final String PERSON = "principal.isPerson()";

    /** Objections and consent. */
    private final ObjectionService objections;

    /** @param objectionService objections and consent */
    public PersonObjectionController(ObjectionService objectionService) {
        this.objections = objectionService;
    }

    /**
     * @param principal the person
     * @param function  STUDY_RHYTHM, RANKING_VISIBILITY or NON_ESSENTIAL_NOTIFICATIONS
     * @return whether they object to it
     */
    @GetMapping("/objections/{function}")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "State of my objection to a processing function")
    public ObjectionResponse objection(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @PathVariable String function) {
        return objections.get(principal.id(), function);
    }

    /**
     * @param principal the person
     * @param function  the function
     * @param body      active flag and strong confirmation
     * @return the new state
     */
    @PutMapping("/objections/{function}")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Object to a processing function, or lift the objection")
    public ObjectionResponse changeObjection(@AuthenticationPrincipal GatewayPrincipal principal,
                                          @PathVariable String function,
                                          @Valid @RequestBody ObjectionBody body) {
        return objections.set(principal.id(), PrivacyScope.key(principal.organizationId()), function,
                body.active(), PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the person
     * @return their AI transfer consent (false until granted)
     */
    @GetMapping("/ai-consent")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "My consent to send data to external AI providers")
    public AiConsentResponse aiConsent(@AuthenticationPrincipal GatewayPrincipal principal) {
        return objections.aiConsent(principal.id());
    }

    /**
     * @param principal the person
     * @param body      granted flag and strong confirmation
     * @return the new state
     */
    @PutMapping("/ai-consent")
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Grant or revoke the AI transfer consent")
    public AiConsentResponse changeAiConsent(@AuthenticationPrincipal GatewayPrincipal principal,
                                          @Valid @RequestBody AiConsentBody body) {
        return objections.changeAiConsent(principal.id(), PrivacyScope.key(principal.organizationId()),
                body.granted(), PrivacyCallers.confirmation(body.confirmation()));
    }
}
