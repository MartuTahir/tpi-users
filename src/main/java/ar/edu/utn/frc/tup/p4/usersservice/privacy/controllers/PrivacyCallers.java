package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ConfirmationBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Small conversions shared by the privacy controllers. */
@SuppressWarnings("PMD.PreserveStackTrace")
final class PrivacyCallers {

    /** Languages of the platform. */
    private static final Set<String> LOCALES = Set.of("es", "en", "pt");

    /** Language used when the header names none we speak. */
    private static final String DEFAULT_LOCALE = "es";

    private PrivacyCallers() {
    }

    /**
     * @param principal the authenticated caller
     * @return the caller as an admin actor
     */
    static Actor actor(GatewayPrincipal principal) {
        return new Actor(principal.id(), principal.organizationId(), principal.sessionId());
    }

    /**
     * @param body the confirmation sent
     * @return the domain value, or null when none was sent
     */
    static Confirmation confirmation(ConfirmationBody body) {
        return body == null ? null : new Confirmation(body.password(), body.twoFactorCode(),
                body.typedScope());
    }

    /**
     * @param acceptLanguage the Accept-Language header, or null
     * @return es, en or pt: the first language of the header we speak, else es
     */
    static String locale(String acceptLanguage) {
        if (acceptLanguage != null) {
            for (String part : acceptLanguage.split(",")) {
                String tag = part.split(";")[0].trim().toLowerCase(Locale.ROOT);
                String language = tag.length() >= 2 ? tag.substring(0, 2) : tag;
                if (LOCALES.contains(language)) {
                    return language;
                }
            }
        }
        return DEFAULT_LOCALE;
    }

    /**
     * @param type  the enum class
     * @param value the text, or null
     * @param field wire name, for the error
     * @param fallback value when {@code value} is null
     * @param <E>   the enum
     * @return the constant
     */
    static <E extends Enum<E>> E parse(Class<E> type, String value, String field, E fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.validation("Invalid " + field + ": " + value);
        }
    }

    /**
     * @param keys data keys, or null
     * @return the keys joined by comma, or null when there are none
     */
    static String joinKeys(List<String> keys) {
        return keys == null || keys.isEmpty() ? null : String.join(",", keys);
    }
}
