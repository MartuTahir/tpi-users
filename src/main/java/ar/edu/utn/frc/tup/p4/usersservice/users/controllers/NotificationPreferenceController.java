package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.NotificationPreferencesResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UpdateNotificationPreferenceRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Own-profile controls and scoped internal preference lookup. */
@RestController
@RequestMapping("${app.api.private-path}")
public class NotificationPreferenceController {

    /** Authority required for the notification service's profile lookup. */
    private static final String PREFERENCE_READ_SCOPE = "users.notification-preferences.read";

    /** Preference operations used by this controller. */
    private final NotificationPreferenceService notificationPreferenceService;

    /** Checks own and internal subject organization context. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * @param service preference operations
     * @param resourceOrganizationGuard checks organization context
     */
    public NotificationPreferenceController(NotificationPreferenceService service,
                                             OrganizationResourceGuard resourceOrganizationGuard) {
        this.notificationPreferenceService = service;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Reads only the authenticated person's preferences.
     * @param principal authenticated person identity
     * @return the caller's preferences without a user identifier
     */
    @GetMapping("/me/notification-preferences")
    @PreAuthorize("principal.isPerson()")
    public NotificationPreferencesResponse getOwn(
            @AuthenticationPrincipal GatewayPrincipal principal) {
        UUID userId = principal.id();
        UUID organizationId = organizationGuard.requireReadableOwnAccount(principal);
        return NotificationPreferencesResponse.own(
                notificationPreferenceService.getPreferences(userId, organizationId));
    }

    /**
     * Updates one key belonging only to the authenticated person.
     * @param principal authenticated person identity
     * @param key closed preference key
     * @param request requested enabled state
     * @return the caller's updated preferences
     */
    @PutMapping("/me/notification-preferences/{key}")
    @PreAuthorize("principal.isPerson()")
    public NotificationPreferencesResponse updateOwn(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @PathVariable String key,
            @Valid @RequestBody UpdateNotificationPreferenceRequest request) {
        UUID userId = principal.id();
        UUID organizationId = organizationGuard.requireWritableOwnAccount(principal);
        PreferenceKey parsed = parseKey(key);
        notificationPreferenceService.updatePreference(userId, parsed, request.enabled());
        return NotificationPreferencesResponse.own(
                notificationPreferenceService.getPreferences(userId, organizationId));
    }

    /**
     * Resolves a user's preferences for the authorized notification service.
     * @param userId user whose resolved preference values are requested
     * @param principal trusted gateway service caller
     * @return the preferences with the user identifier
     */
    @GetMapping("/internal/notification-preferences/{userId}")
    @PreAuthorize("hasRole('MS') and hasAuthority('" + PREFERENCE_READ_SCOPE + "')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PREFERENCE_READ_SCOPE,
            serviceScopes = {PREFERENCE_READ_SCOPE})
    public NotificationPreferencesResponse getForService(@AuthenticationPrincipal GatewayPrincipal principal,
                                                         @PathVariable UUID userId) {
        UUID organizationId = organizationGuard.requireReadableTarget(principal, userId);
        return NotificationPreferencesResponse.from(userId,
                notificationPreferenceService.getPreferences(userId, organizationId));
    }

    /**
     * Accepts only a closed preference key.
     * @param key client supplied key
     * @return the matching enum key
     */
    private PreferenceKey parseKey(String key) {
        try {
            return notificationPreferenceService.parseKey(key);
        } catch (IllegalArgumentException exception) {
            ApiException failure = ApiException.invalidValue(
                    "The notification preference key is invalid.", "key");
            failure.initCause(exception);
            throw failure;
        }
    }
}
