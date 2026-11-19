package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Organization identity and brand settings. {@link DynamicUpdate} because the settings screen saves
 * several of them in parallel requests: writing every column would let one undo the other.
 */
@Entity
@DynamicUpdate
@SuppressWarnings({"PMD.CommentSize", "PMD.NullAssignment"})
@Table(name = "organizations")
public class Organization {

    /** Maximum organization slug length. */
    private static final int MAX_SLUG_LENGTH = 40;
    /** Maximum display-name length. */
    private static final int MAX_NAME_LENGTH = 160;
    /** Maximum status value length. */
    private static final int MAX_STATUS_LENGTH = 20;
    /** Maximum logo URL length. */
    private static final int MAX_LOGO_URL_LENGTH = 2048;
    /** Maximum uploaded-logo object key length. */
    private static final int MAX_LOGO_REF_LENGTH = 512;
    /** Maximum primary-color value length. */
    private static final int MAX_PRIMARY_COLOR_LENGTH = 32;
    /** Maximum mascot value length. */
    private static final int MAX_MASCOT_LENGTH = 32;

    /** Pattern accepted for public organization slugs. */
    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{2,39}$");

    /** Stable organization identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Public slug used to select this organization. */
    @Column(name = "slug", nullable = false, updatable = false, length = MAX_SLUG_LENGTH)
    private String slug;

    /** Display name shown to users. */
    @Column(name = "name", nullable = false, length = MAX_NAME_LENGTH)
    private String name;

    /** Whether the organization accepts public traffic. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = MAX_STATUS_LENGTH)
    private Status status;

    /** Lifecycle state most recently written to the Kafka outbox. */
    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_published_status", length = MAX_STATUS_LENGTH)
    private Status lifecyclePublishedStatus;

    /** Optional login/sidebar/topbar name; the organization name applies when absent. */
    @Column(name = "display_name", length = MAX_NAME_LENGTH)
    private String displayName;

    /** Optional logo URL used by the public organization context. */
    @Column(name = "logo_url", length = MAX_LOGO_URL_LENGTH)
    private String logoUrl;

    /** Object key of an uploaded logo; never set together with {@link #logoUrl}. */
    @Column(name = "logo_ref", length = MAX_LOGO_REF_LENGTH)
    private String logoRef;

    /** Optional brand color in the frontend's CSS color format. */
    @Column(name = "primary_color", length = MAX_PRIMARY_COLOR_LENGTH)
    private String primaryColor;

    /** Initial administrator invitation provisioned by platform onboarding. */
    @Column(name = "initial_admin_invitation_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID initialAdminInvitationId;

    /** Whether students must link a Git provider during onboarding; false until an admin requires it. */
    @Column(name = "git_link_required", nullable = false)
    private boolean gitLinkRequired;

    /** Mascot the organization shows; {@code NONE} until an admin picks one. */
    @Enumerated(EnumType.STRING)
    @Column(name = "mascot", nullable = false, length = MAX_MASCOT_LENGTH)
    private Mascot mascot = Mascot.NONE;

    /** Whether the mascot is shown on sign-in and registration. */
    @Column(name = "mascot_on_sign_in", nullable = false)
    private boolean mascotOnSignIn;

    /** Whether students see the mascot once signed in. */
    @Column(name = "mascot_for_students", nullable = false)
    private boolean mascotForStudents;

    /** Whether professors and administrators see the mascot once signed in. */
    @Column(name = "mascot_for_staff", nullable = false)
    private boolean mascotForStaff;

    /** Own maximum of trusted devices per user; {@code null} follows the platform value. */
    @Column(name = "trusted_devices_max")
    private Integer trustedDevicesMax;

    /** Creation time of this organization. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Last update time of this organization. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Used by JPA to load persisted organizations. */
    protected Organization() {
        // JPA instantiates organizations through this constructor.
    }

    /** Creates an active organization with an immutable, validated slug.
     *
     * @param slug public slug used to select the organization
     * @param name display name shown to users
     * @return the new active organization
     */
    public static Organization create(String slug, String name) {
        Organization organization = new Organization();
        organization.id = UUID.randomUUID();
        organization.slug = validateSlug(slug);
        organization.name = requireName(name);
        organization.status = Status.ACTIVE;
        organization.createdAt = Instant.now();
        organization.updatedAt = organization.createdAt;
        return organization;
    }

    private static String validateSlug(String value) {
        if (value == null || !SLUG_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("Organization slug is invalid.");
        }
        return value;
    }

    private static String requireName(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Organization name is required.");
        }
        return value;
    }

    /** Updates the organization brand fields.
     *
     * @param newName display name shown to users
     * @param newLogoUrl optional external logo URL; a non-null one replaces an uploaded logo
     * @param newPrimaryColor optional primary brand color
     */
    public void updateBrand(String newName, String newLogoUrl, String newPrimaryColor) {
        this.name = requireName(newName);
        this.logoUrl = newLogoUrl;
        if (newLogoUrl != null) {
            this.logoRef = null;
        }
        this.primaryColor = newPrimaryColor;
        this.updatedAt = Instant.now();
    }

    /** Replaces the branding shown on the public entry page and in the app shell.
     *
     * @param newDisplayName optional display name, or null to fall back to the name
     * @param newLogoUrl external https logo URL, replaces an uploaded one
     * @param newPrimaryColor optional hex brand color
     */
    public void updateBranding(String newDisplayName, String newLogoUrl, String newPrimaryColor) {
        this.displayName = newDisplayName;
        this.logoUrl = newLogoUrl;
        if (newLogoUrl != null) {
            this.logoRef = null;
        }
        this.primaryColor = newPrimaryColor;
        this.updatedAt = Instant.now();
    }

    /** Makes an uploaded object the logo, dropping any external logo URL.
     *
     * @param newLogoRef object key of the confirmed logo
     */
    public void changeLogo(String newLogoRef) {
        this.logoRef = newLogoRef;
        this.logoUrl = null;
        this.updatedAt = Instant.now();
    }

    /** Removes the logo, uploaded or external. */
    public void clearLogo() {
        this.logoRef = null;
        this.logoUrl = null;
        this.updatedAt = Instant.now();
    }

    /** Suspends the organization without deleting its data. */
    public void suspend() {
        this.status = Status.SUSPENDED;
        this.updatedAt = Instant.now();
    }

    /** Reactivates the organization without changing its slug. */
    public void activate() {
        this.status = Status.ACTIVE;
        this.updatedAt = Instant.now();
    }

    /** Records the invitation that grants the initial organization-admin pack.
     *
     * @param invitationId the staff invitation used for initial provisioning
     */
    public void setInitialAdminInvitation(UUID invitationId) {
        if (invitationId == null) {
            throw new IllegalArgumentException("Initial administrator invitation is required.");
        }
        this.initialAdminInvitationId = invitationId;
        this.updatedAt = Instant.now();
    }

    /** @return a monotonic revision that lets Redis discard stale writes */
    public long statusRevision() {
        return updatedAt.toEpochMilli();
    }

    /** Refreshes the persisted update timestamp before a write.
     *
     * @implSpec Overrides update the timestamp for every persisted mutation.
     */
    @PreUpdate
    void touchUpdatedAt() {
        this.updatedAt = Instant.now();
    }

    /** @return the stable organization identifier
     * @implSpec Overrides must return the persisted identifier unchanged.
     */
    public UUID getId() {
        return id;
    }

    /** @return the public organization slug
     * @implSpec Overrides must return the persisted slug unchanged.
     */
    public String getSlug() {
        return slug;
    }

    /** @return the display name
     * @implSpec Overrides must return the persisted name unchanged.
     */
    public String getName() {
        return name;
    }

    /** @return the name shown to users, falling back to the organization name */
    public String getDisplayName() {
        return displayName == null || displayName.isBlank() ? name : displayName;
    }

    /** @return the stored display name, or {@code null} when none was set */
    public String getStoredDisplayName() {
        return displayName;
    }

    /** @return the organization status
     * @implSpec Overrides must return the persisted status unchanged.
     */
    public Status getStatus() {
        return status;
    }

    /** @return the lifecycle status most recently written to the Kafka outbox, or {@code null} before backfill */
    public Status getLifecyclePublishedStatus() {
        return lifecyclePublishedStatus;
    }

    /** Records the current status as written to the Kafka outbox in the current transaction. */
    public void markLifecyclePublishedStatus() {
        this.lifecyclePublishedStatus = status;
    }

    /** @return the optional external logo URL
     * @implSpec Overrides must return the persisted logo URL unchanged.
     */
    public String getLogoUrl() {
        return logoUrl;
    }

    /** @return the object key of the uploaded logo, or {@code null}
     * @implSpec Overrides must return the persisted logo key unchanged.
     */
    public String getLogoRef() {
        return logoRef;
    }

    /** @return the optional primary brand color
     * @implSpec Overrides must return the persisted primary color unchanged.
     */
    public String getPrimaryColor() {
        return primaryColor;
    }

    /** @return the initial administrator invitation, or {@code null} before onboarding */
    public UUID getInitialAdminInvitationId() {
        return initialAdminInvitationId;
    }

    /** @return whether organization students must link a Git provider */
    public boolean isGitLinkRequired() {
        return gitLinkRequired;
    }

    /** Changes the organization-specific Git provider onboarding rule.
     * @param required whether students must link a provider
     */
    public void setGitLinkRequired(boolean required) {
        this.gitLinkRequired = required;
        this.updatedAt = Instant.now();
    }

    /** @return the mascot the organization shows, {@code NONE} when off */
    public Mascot getMascot() {
        return mascot;
    }

    /** @return whether the mascot is shown on sign-in and registration */
    public boolean isMascotOnSignIn() {
        return mascotOnSignIn;
    }

    /** @return whether students see the mascot once signed in */
    public boolean isMascotForStudents() {
        return mascotForStudents;
    }

    /** @return whether professors and administrators see the mascot once signed in */
    public boolean isMascotForStaff() {
        return mascotForStaff;
    }

    /** Changes the mascot and where it is shown. With {@code NONE} every place is stored as off.
     * @param newMascot the mascot to show, or {@code NONE} to turn it off
     * @param onSignIn whether it is shown on sign-in and registration
     * @param forStudents whether students see it once signed in
     * @param forStaff whether professors and administrators see it once signed in
     */
    public void changeMascot(Mascot newMascot, boolean onSignIn, boolean forStudents, boolean forStaff) {
        boolean off = newMascot == Mascot.NONE;
        this.mascot = newMascot;
        this.mascotOnSignIn = !off && onSignIn;
        this.mascotForStudents = !off && forStudents;
        this.mascotForStaff = !off && forStaff;
        this.updatedAt = Instant.now();
    }

    /** @return the mascot to show before a session exists, {@code NONE} when sign-in is off */
    public Mascot signInMascot() {
        return mascotOnSignIn ? mascot : Mascot.NONE;
    }

    /** Mascot a signed-in person of this organization sees.
     * @param role role of the signed-in person
     * @return the mascot, {@code NONE} when their group does not see it
     */
    public Mascot mascotFor(Role role) {
        boolean shown = role == Role.STUDENT ? mascotForStudents : mascotForStaff;
        return shown ? mascot : Mascot.NONE;
    }

    /** @return the own maximum of trusted devices, or {@code null} to follow the platform value */
    public Integer getTrustedDevicesMax() {
        return trustedDevicesMax;
    }

    /** Changes the organization-specific maximum of trusted devices.
     * @param max maximum per user; 0 turns the feature off
     */
    public void setTrustedDevicesMax(int max) {
        this.trustedDevicesMax = max;
        this.updatedAt = Instant.now();
    }

    /** @return the organization creation time
     * @implSpec Overrides must return the persisted creation time unchanged.
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** @return the latest organization update time
     * @implSpec Overrides must return the persisted update time unchanged.
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Lifecycle state used by the organization bootstrap. */
    public enum Status { ACTIVE, SUSPENDED }
}
