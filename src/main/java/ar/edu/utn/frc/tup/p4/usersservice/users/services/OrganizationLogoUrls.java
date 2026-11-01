package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The one place that decides what {@code logo_url} an organization exposes: the
 * public path of its uploaded logo when it has one, the external URL otherwise.
 * The path is relative because the browser reaches it through the same origin
 * that proxies {@code /api}; mail needs an absolute address, so it prefixes the
 * public frontend URL.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class OrganizationLogoUrls {

    /** Public API path, e.g. {@code /api/users/public}. */
    private final String publicPath;
    /** Public frontend origin without a trailing slash. */
    private final String frontUrl;

    /**
     * @param publicApiPath public API path
     * @param frontendUrl public frontend URL
     */
    public OrganizationLogoUrls(@Value("${app.api.public-path}") String publicApiPath,
                                @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrl) {
        this.publicPath = publicApiPath;
        this.frontUrl = frontendUrl.endsWith("/") ? frontendUrl.substring(0, frontendUrl.length() - 1) : frontendUrl;
    }

    /**
     * @param organization the organization
     * @return the relative public path of its uploaded logo, its external URL, or {@code null}
     */
    public String url(Organization organization) {
        String version = LogoRules.versionOf(organization.getLogoRef());
        return version == null ? organization.getLogoUrl()
                : publicPath + "/organizations/" + organization.getSlug() + "/logo/" + version;
    }

    /**
     * @param organization the organization
     * @return an absolute address a mail client can load, its external URL, or {@code null}
     */
    public String mailUrl(Organization organization) {
        String version = LogoRules.versionOf(organization.getLogoRef());
        return version == null ? organization.getLogoUrl() : frontUrl + url(organization);
    }
}
