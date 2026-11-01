package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLogoService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationEntryService.OrganizationPublicResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.InputStream;

/** Public organization context required before organization-scoped sign-in. */
@RestController
@RequestMapping("${app.api.public-path}/organizations")
public final class OrganizationPublicController {

    /** Resolves the active organization and its public entry settings. */
    private final OrganizationEntryService organizations;

    /** Reads the uploaded logo of an organization. */
    private final OrganizationLogoService logos;

    /** Creates the public organization context endpoint.
     *
     * @param organizationEntryService organization context resolver
     * @param organizationLogoService uploaded logo reader
     */
    public OrganizationPublicController(OrganizationEntryService organizationEntryService,
                                        OrganizationLogoService organizationLogoService) {
        this.organizations = organizationEntryService;
        this.logos = organizationLogoService;
    }

    /** Returns branding and entry methods for an active organization.
     *
     * @param slug public organization slug
     * @return public entry context for the selected organization
     */
    @Operation(summary = "Public organization entry context",
            description = "Returns branding and available entry methods without account data.")
    @ApiResponse(responseCode = "200", description = "Public organization context.")
    @ApiResponse(responseCode = "404", description = "Unknown or inactive organization.")
    @GetMapping("/{slug}")
    public OrganizationPublicResponse context(@PathVariable String slug) {
        return organizations.publicContext(slug);
    }

    /** Streams the current uploaded logo of an active organization.
     *
     * @param slug public organization slug
     * @param version the uuid of the current logo, as carried by its {@code logo_url}
     * @param ifNoneMatch optional ETag condition
     * @return the image bytes, or 304
     */
    @Operation(summary = "Public organization logo",
            description = "Anonymous read of the uploaded logo. The URL changes with every new logo, so the "
                    + "response is cached for a year as immutable.")
    @ApiResponse(responseCode = "200", description = "The image with its stored content type.")
    @ApiResponse(responseCode = "304", description = "The caller already has this logo.")
    @ApiResponse(responseCode = "404", description = "Unknown or inactive organization, no uploaded logo, or a "
            + "version that is not the current one.")
    @GetMapping("/{slug}/logo/{version}")
    public ResponseEntity<StreamingResponseBody> logo(
            @PathVariable String slug, @PathVariable String version,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        if (notModified(slug, version, ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers(version)).build();
        }
        // The stream opens only when the body is written, so it cannot leak.
        OrganizationLogoService.Logo logo = logos.stat(slug, version);
        StreamingResponseBody body = output -> {
            try (InputStream input = logos.open(slug, version).body()) {
                input.transferTo(output);
            }
        };
        return ResponseEntity.ok().headers(entityHeaders(logo)).body(body);
    }

    /** Same as the GET without a body.
     *
     * @param slug public organization slug
     * @param version the uuid of the current logo
     * @param ifNoneMatch optional ETag condition
     * @return the logo headers, or 304
     */
    @Operation(summary = "Public organization logo headers")
    @ApiResponse(responseCode = "200", description = "The logo metadata.")
    @ApiResponse(responseCode = "304", description = "The caller already has this logo.")
    @ApiResponse(responseCode = "404", description = "No such logo.")
    @RequestMapping(value = "/{slug}/logo/{version}", method = RequestMethod.HEAD)
    public ResponseEntity<Void> logoHead(
            @PathVariable String slug, @PathVariable String version,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        if (notModified(slug, version, ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers(version)).build();
        }
        OrganizationLogoService.Logo logo = logos.stat(slug, version);
        return ResponseEntity.ok().headers(entityHeaders(logo)).build();
    }

    // Database only: a stale or unknown version is still a 404.
    private boolean notModified(String slug, String version, String ifNoneMatch) {
        if (ifNoneMatch == null || !matches(ifNoneMatch, version)) {
            return false;
        }
        logos.requireCurrent(slug, version);
        return true;
    }

    private static HttpHeaders headers(String version) {
        HttpHeaders headers = new HttpHeaders();
        headers.setETag("\"" + version + "\"");
        headers.set(HttpHeaders.CACHE_CONTROL, "public, max-age=31536000, immutable");
        headers.add("X-Content-Type-Options", "nosniff");
        return headers;
    }

    private static HttpHeaders entityHeaders(OrganizationLogoService.Logo logo) {
        HttpHeaders headers = headers(logo.version());
        headers.setContentType(MediaType.parseMediaType(logo.contentType()));
        headers.setContentLength(logo.length());
        return headers;
    }

    private static boolean matches(String header, String version) {
        String expected = "\"" + version + "\"";
        for (String candidate : header.split(",")) {
            String trimmed = candidate.trim();
            if ("*".equals(trimmed)
                    || expected.equals(trimmed.startsWith("W/") ? trimmed.substring(2) : trimmed)) {
                return true;
            }
        }
        return false;
    }
}
