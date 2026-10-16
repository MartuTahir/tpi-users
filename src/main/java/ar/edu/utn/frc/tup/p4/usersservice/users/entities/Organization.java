package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

/** Organization identity and brand settings. */
@Entity
@Table(name = "organizations")
public class Organization {

    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{2,39}$");

    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    @Column(name = "slug", nullable = false, updatable = false, length = 40)
    private String slug;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "logo_url", length = 2048)
    private String logoUrl;

    @Column(name = "primary_color", length = 32)
    private String primaryColor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Organization() {
        // JPA instantiates organizations through this constructor.
    }

    /** Creates an active organization with an immutable, validated slug. */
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
        if (value == null || value.isBlank() || value.length() > 160) {
            throw new IllegalArgumentException("Organization name is required.");
        }
        return value;
    }

    /** Updates the organization brand fields. */
    public void updateBrand(String name, String logoUrl, String primaryColor) {
        this.name = requireName(name);
        this.logoUrl = logoUrl;
        this.primaryColor = primaryColor;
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

    @PreUpdate
    void touchUpdatedAt() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getSlug() { return slug; }
    public String getName() { return name; }
    public Status getStatus() { return status; }
    public String getLogoUrl() { return logoUrl; }
    public String getPrimaryColor() { return primaryColor; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    /** Lifecycle state used by the organization bootstrap. */
    public enum Status { ACTIVE, SUSPENDED }
}
