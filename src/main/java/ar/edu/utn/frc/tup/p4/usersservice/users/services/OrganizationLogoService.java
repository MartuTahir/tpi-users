package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.UUID;

/**
 * Organization logo storage: issues the presigned upload, verifies and promotes
 * the uploaded object, and serves the public read. The same direct-to-storage
 * flow as the avatar ({@link ProfileImageStorage}); who may change a logo and
 * what is audited stay with {@link PlatformOrganizationService}.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class OrganizationLogoService {

    /** Logger; never receives keys or URLs. */
    private static final Logger LOG = LoggerFactory.getLogger(OrganizationLogoService.class);

    /** How a logo failure is worded for the client. */
    private static final ProfileImageStorage.Errors ERRORS = new ProfileImageStorage.Errors() {
        @Override
        public ApiException invalid(String detail, MediaRejection rejection) {
            return ApiException.invalidLogo(detail, rejection);
        }

        @Override
        public ApiException notUploaded() {
            return ApiException.logoNotUploaded();
        }
    };

    /** Shared object-storage operations. */
    private final ProfileImageStorage storage;
    /** Organization persistence, for the anonymous read. */
    private final OrganizationRepository organizations;
    /** Resolves the logo address an organization exposes. */
    private final OrganizationLogoUrls urls;

    /**
     * A logo as the public endpoint serves it.
     *
     * @param version the uuid in the stored key; it changes with every new logo
     * @param contentType the stored media type
     * @param length the stored size in bytes
     * @param body the open stream, or {@code null} for a metadata-only read
     */
    public record Logo(String version, String contentType, long length, InputStream body) { }

    /**
     * @param profileImageStorage shared object-storage operations
     * @param organizationRepository organization persistence
     * @param organizationLogoUrls logo address resolution
     */
    public OrganizationLogoService(ProfileImageStorage profileImageStorage,
                                   OrganizationRepository organizationRepository,
                                   OrganizationLogoUrls organizationLogoUrls) {
        this.storage = profileImageStorage;
        this.organizations = organizationRepository;
        this.urls = organizationLogoUrls;
    }

    /**
     * @param organization the organization
     * @return the relative public path of its uploaded logo, its external URL, or {@code null}
     */
    public String url(Organization organization) {
        return urls.url(organization);
    }

    /**
     * Issues a presigned PUT for a new logo object. It is not tied to an
     * organization, so the create flow can use it before the organization exists.
     *
     * @param actorId the platform actor
     * @param contentType MIME type of the image to upload
     * @param size size of the image in bytes
     * @return the URL to PUT to, the object key and when the URL expires
     */
    public AvatarUploadResponse requestUpload(UUID actorId, String contentType, long size) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String ext = LogoRules.extensionFor(contentType);
        LogoRules.requireAllowedSize(size);
        storage.requireConfigured();
        // Under pending/, never organizations/: an unconfirmed upload must not need a cleanup
        // job reasoning about the live logo; the lifecycle rule on pending/ expires it.
        String key = LogoRules.PENDING_PREFIX + actorId + "/" + UUID.randomUUID() + "." + ext;
        return storage.presign(key, type, size);
    }

    /**
     * Verifies an upload and copies it to its final key. The caller saves the key
     * on the organization inside its transaction; a rollback deletes the promoted
     * object, so a failed save never leaves a stray live logo. Must run inside that
     * transaction.
     *
     * @param actorId the platform actor, who must own the pending key
     * @param pendingKey the key returned by {@link #requestUpload}
     * @param organizationId the organization the logo will belong to
     * @return the final object key
     */
    public String promote(UUID actorId, String pendingKey, UUID organizationId) {
        storage.requireConfigured();
        if (!LogoRules.isPendingKeyFor(actorId, pendingKey)) {
            throw ApiException.accessDenied();
        }
        ProfileImageStorage.Verified stored = storage.verifyUploaded(pendingKey, LogoRules.MAX_BYTES, ERRORS);
        String key = LogoRules.toFinalKey(pendingKey, organizationId);
        storage.promote(pendingKey, key);
        storage.requireSignature(pendingKey, key, stored.extension(), stored.length(), ERRORS);
        // Keep pending/ until the transaction commits, so a rollback can retry the confirm.
        storage.deleteAfterCommit(pendingKey);
        OnRollback.run(() -> storage.deleteQuietly(key));
        return key;
    }

    /**
     * Removes a replaced or cleared logo once the change is committed. Best effort.
     *
     * @param ref the object key, or {@code null}
     */
    public void deleteAfterCommit(String ref) {
        if (ref != null) {
            storage.deleteAfterCommit(ref);
        }
    }

    /**
     * Metadata of the current logo of an active organization.
     *
     * @param slug public organization slug
     * @param version the version taken from the URL
     * @return the logo without a body
     */
    public Logo stat(String slug, String version) {
        String ref = currentRef(slug, version);
        return storage.stat(ref).map(object -> toLogo(version, object)).orElseThrow(ApiException::routeNotFound);
    }

    /**
     * Opens the current logo of an active organization; the caller closes the body.
     *
     * @param slug public organization slug
     * @param version the version taken from the URL
     * @return the logo with its stream
     */
    public Logo open(String slug, String version) {
        String ref = currentRef(slug, version);
        return storage.open(ref).map(object -> toLogo(version, object)).orElseThrow(ApiException::routeNotFound);
    }

    private String currentRef(String slug, String version) {
        Organization organization = organizations.findBySlugAndStatus(slug, Organization.Status.ACTIVE)
                .orElseThrow(ApiException::routeNotFound);
        String ref = organization.getLogoRef();
        // Unknown organization, no logo and a stale version look the same from outside.
        if (ref == null || !version.equals(LogoRules.versionOf(ref))) {
            throw ApiException.routeNotFound();
        }
        storage.requireConfigured();
        return ref;
    }

    // Response headers are built from the stored type and size: an object that cannot yield valid ones is
    // not served, and the stream it came with is closed here rather than leaked by the caller.
    private static Logo toLogo(String version, ProfileImageStorage.Stored object) {
        if (AvatarRules.extensionOfType(object.contentType()) == null || object.length() < 1) {
            closeQuietly(object.body());
            throw ApiException.routeNotFound();
        }
        return new Logo(version, object.contentType(), object.length(), object.body());
    }

    private static void closeQuietly(InputStream body) {
        if (body != null) {
            try {
                body.close();
            } catch (IOException e) {
                LOG.debug("Could not close a rejected logo stream: {}", e.getClass().getSimpleName());
            }
        }
    }
}
