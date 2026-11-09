package ar.edu.utn.frc.tup.p4.usersservice.privacy.evidence;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.RectificationItemBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.storage.PrivacyObjectStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The evidence a person attaches to a data-rights request (an identity document, a power of attorney, a proof
 * of the corrected value). The file is checked by its content (PDF, JPEG or PNG, never by its name), limited in
 * size, and images are re-encoded so the metadata they carry (EXIF, GPS) is dropped. It waits under
 * {@code pending/<owner>/} until a request claims it, then moves under the request; only an administrator who
 * can see the request reads it, with a privacy elevation, and every read is logged. It lives and goes with the
 * request (category C).
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects",
        "PMD.TooManyMethods", "PMD.AvoidInstantiatingObjectsInLoops", "PMD.GodClass", "PMD.PreserveStackTrace"})
@Service
public class EvidenceService {

    /** PDF. */
    public static final String PDF = "application/pdf";

    /** JPEG. */
    public static final String JPEG = "image/jpeg";

    /** PNG. */
    public static final String PNG = "image/png";

    /** Most pending files one person may hold at a time. */
    private static final int MAX_PENDING = 10;

    /** Hours a file may wait unclaimed. */
    private static final int PENDING_HOURS = 24;

    /** First bytes of a PNG. */
    private static final byte[] PNG_MAGIC = {(byte) 0x89, (byte) 0x50, (byte) 0x4E, (byte) 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    /** First bytes of a JPEG. */
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    /** First bytes of a PDF. */
    private static final byte[] PDF_MAGIC = {0x25, 0x50, 0x44, 0x46, 0x2D};

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Object storage. */
    private final PrivacyObjectStore store;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /** Bucket of the evidence. */
    private final String bucket;

    /** Largest file, in bytes. */
    private final long maxBytes;

    /**
     * @param jdbcTemplate JDBC access
     * @param objectStore  object storage
     * @param auditService audit chains
     * @param transactions transaction manager
     * @param systemClock  clock
     * @param evidenceBucket bucket of the evidence
     * @param limit        largest file, in bytes
     */
    public EvidenceService(JdbcTemplate jdbcTemplate, PrivacyObjectStore objectStore,
                           PrivacyAuditService auditService, PlatformTransactionManager transactions,
                           Clock systemClock,
                           @Value("${users.privacy.evidence.bucket:users-privacy-evidence}") String evidenceBucket,
                           @Value("${users.privacy.evidence.max-bytes:5242880}") long limit) {
        this.jdbc = jdbcTemplate;
        this.store = objectStore;
        this.audit = auditService;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
        this.bucket = evidenceBucket;
        this.maxBytes = limit;
    }

    /**
     * Stores a file as pending evidence of a person.
     *
     * @param ownerId    the person the evidence is about
     * @param uploaderId who uploads it (the person or staff on their behalf)
     * @param content    the file
     * @return the evidence id
     */
    public UUID upload(UUID ownerId, UUID uploaderId, byte[] content) {
        if (content.length > maxBytes) {
            throw ApiException.privacy(UsersErrorCode.USERS_EVIDENCE_TOO_LARGE, "Too large",
                    "The file is larger than the limit.", Map.of("max_bytes", maxBytes));
        }
        String type = sniff(content);
        byte[] clean = JPEG.equals(type) || PNG.equals(type) ? reencode(content, type) : content;
        Integer pending = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_evidence WHERE owner_user_id = ? AND "
                + "status = 'PENDING'", Integer.class, ownerId.toString());
        if (pending != null && pending >= MAX_PENDING) {
            throw ApiException.validation("Too many files waiting for a request");
        }
        UUID id = UUID.randomUUID();
        String key = "pending/" + ownerId + "/" + id;
        store.put(bucket, key, clean, type);
        transaction.executeWithoutResult(tx -> jdbc.update("INSERT INTO privacy_evidence (id, owner_user_id, "
                + "uploaded_by, scope_key, object_key, content_type, size_bytes, status, created_at) VALUES "
                + "(?, ?, ?, ?, ?, ?, ?, 'PENDING', ?)", id.toString(), ownerId.toString(), uploaderId.toString(),
                scopeOf(ownerId), key, type, clean.length, now()));
        return id;
    }

    /**
     * The evidence ids a request names, from its own list and from the evidence reference of its items.
     *
     * @param ids   the request-level ids, or null
     * @param items the rectification items, or null
     * @return every distinct id
     */
    public static List<UUID> idsOf(List<UUID> ids, List<RectificationItemBody> items) {
        java.util.Set<UUID> all = new LinkedHashSet<>(ids == null ? List.of() : ids);
        for (RectificationItemBody item : items == null ? List.<RectificationItemBody>of() : items) {
            if (item.evidenceRef() != null && !item.evidenceRef().isBlank()) {
                try {
                    all.add(UUID.fromString(item.evidenceRef()));
                } catch (IllegalArgumentException e) {
                    throw notFound();
                }
            }
        }
        return new ArrayList<>(all);
    }

    /**
     * Checks that every id is a pending file of the person, before the request is created.
     *
     * @param ids     evidence ids
     * @param ownerId the person
     */
    public void requireUsable(Collection<UUID> ids, UUID ownerId) {
        for (UUID id : ids) {
            Integer found = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_evidence WHERE id = ? AND "
                    + "owner_user_id = ? AND status = 'PENDING'", Integer.class, id.toString(), ownerId.toString());
            if (found == null || found == 0) {
                throw notFound();
            }
        }
    }

    /**
     * Moves the files out of {@code pending/} and attaches them to the request.
     *
     * @param ids     evidence ids already checked with {@link #requireUsable}
     * @param request the request that was just created
     */
    public void attach(Collection<UUID> ids, DataRequest request) {
        for (UUID id : new LinkedHashSet<>(ids)) {
            Map<String, Object> row = jdbc.queryForMap("SELECT object_key, content_type FROM privacy_evidence WHERE "
                    + "id = ?", id.toString());
            String from = (String) row.get("object_key");
            String to = "requests/" + request.id() + "/" + id;
            byte[] content = store.get(bucket, from).orElseThrow(EvidenceService::notFound);
            store.put(bucket, to, content, (String) row.get("content_type"));
            store.delete(bucket, from);
            transaction.executeWithoutResult(tx -> {
                jdbc.update("UPDATE privacy_evidence SET status = 'ATTACHED', object_key = ?, data_request_id = ?, "
                        + "attached_at = ? WHERE id = ? AND status = 'PENDING'", to, request.id().toString(), now(),
                        id.toString());
                audit.action(DataRequestService.chainScope(request), "EVIDENCE_ATTACHED", null, request.userId(),
                        request.number(), "evidence=" + id, null);
            });
        }
    }

    /**
     * @param request the request
     * @return its evidence, newest first (metadata only)
     */
    public List<Map<String, Object>> list(DataRequest request) {
        return jdbc.queryForList("SELECT id, content_type, size_bytes, attached_at FROM privacy_evidence WHERE "
                + "data_request_id = ? AND status = 'ATTACHED' ORDER BY attached_at DESC",
                request.id().toString());
    }

    /**
     * Reads one file of a request. The caller already proved the elevation and may see the request; the read is
     * logged.
     *
     * @param request    the request
     * @param evidenceId the file
     * @param readerId   who reads
     * @return the file
     */
    public Stored read(DataRequest request, UUID evidenceId, UUID readerId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT object_key, content_type FROM privacy_evidence "
                + "WHERE id = ? AND data_request_id = ? AND status = 'ATTACHED'", evidenceId.toString(),
                request.id().toString());
        if (rows.isEmpty()) {
            throw notFound();
        }
        byte[] content = store.get(bucket, (String) rows.get(0).get("object_key")).orElseThrow(EvidenceService::notFound);
        transaction.executeWithoutResult(tx -> audit.access(DataRequestService.chainScope(request), "EVIDENCE_READ",
                readerId, request.userId(), evidenceId.toString()));
        return new Stored((String) rows.get(0).get("content_type"), content);
    }

    /**
     * Deletes the files nobody claimed within a day.
     *
     * @return how many were deleted
     */
    public int sweepPending() {
        List<Map<String, Object>> stale = jdbc.queryForList("SELECT id, object_key FROM privacy_evidence WHERE "
                + "status = 'PENDING' AND created_at <= ?", now().minusHours(PENDING_HOURS));
        for (Map<String, Object> row : stale) {
            store.delete(bucket, (String) row.get("object_key"));
            jdbc.update("DELETE FROM privacy_evidence WHERE id = ?", row.get("id"));
        }
        return stale.size();
    }

    /**
     * Deletes the evidence of people whose sealed identity ended (the request and its evidence go together).
     *
     * @param userIds the people
     * @return how many files were deleted
     */
    public int deleteOf(Collection<String> userIds) {
        int deleted = 0;
        List<String> ids = new ArrayList<>(userIds);
        for (String userId : ids) {
            for (Map<String, Object> row : jdbc.queryForList("SELECT id, object_key FROM privacy_evidence WHERE "
                    + "owner_user_id = ?", userId)) {
                store.delete(bucket, (String) row.get("object_key"));
                jdbc.update("DELETE FROM privacy_evidence WHERE id = ?", row.get("id"));
                deleted++;
            }
        }
        return deleted;
    }

    private static boolean startsWith(byte[] content, byte[] magic) {
        return content.length >= magic.length && java.util.Arrays.equals(content, 0, magic.length, magic, 0, magic.length);
    }

    private static String sniff(byte[] content) {
        if (startsWith(content, PNG_MAGIC)) {
            return PNG;
        }
        if (startsWith(content, JPEG_MAGIC)) {
            return JPEG;
        }
        if (startsWith(content, PDF_MAGIC)) {
            return PDF;
        }
        throw ApiException.privacy(UsersErrorCode.USERS_EVIDENCE_TYPE_NOT_ALLOWED, "Type not allowed",
                "Only PDF, JPEG and PNG files are accepted.", Map.of("allowed", List.of(PDF, JPEG, PNG)));
    }

    /**
     * Decoding and writing the image again leaves out every metadata block (EXIF, GPS, comments).
     *
     * @param content the image
     * @param type    JPEG or PNG
     * @return the image without metadata
     */
    private static byte[] reencode(byte[] content, String type) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(content));
            if (image == null) {
                throw typeNotAllowed();
            }
            BufferedImage target = image;
            if (JPEG.equals(type) && image.getColorModel().hasAlpha()) {
                target = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
                target.getGraphics().drawImage(image, 0, 0, null);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(target, JPEG.equals(type) ? "jpeg" : "png", out)) {
                throw typeNotAllowed();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw typeNotAllowed();
        }
    }

    private String scopeOf(UUID userId) {
        List<String> rows = jdbc.queryForList("SELECT organization_id FROM users WHERE id = ?", String.class,
                userId.toString());
        return rows.isEmpty() || rows.get(0) == null ? PrivacyScope.PLATFORM : rows.get(0);
    }

    private static ApiException typeNotAllowed() {
        return ApiException.privacy(UsersErrorCode.USERS_EVIDENCE_TYPE_NOT_ALLOWED, "Type not allowed",
                "The image cannot be read.", Map.of("allowed", List.of(PDF, JPEG, PNG)));
    }

    private static ApiException notFound() {
        return ApiException.privacy(UsersErrorCode.USERS_EVIDENCE_NOT_FOUND, "Not found",
                "No such evidence.", Map.of());
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(Instant.from(clock.instant()), ZoneOffset.UTC);
    }

    /**
     * An evidence file as the administrator receives it.
     *
     * @param contentType its media type
     * @param content     its bytes
     */
    public record Stored(String contentType, byte[] content) { }
}
