package ar.edu.utn.frc.tup.p4.usersservice.privacy.export;

import ar.edu.utn.frc.tup.p4.privacy.wire.PrivacyEventTypes;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyNotifier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestAction;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestType;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.PrivacyProfileService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.storage.PrivacyObjectStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The access right: an APPROVED ACCESS request is executed by collecting one
 * part per expected service (users builds its own; the others upload theirs
 * through the internal endpoint, never as a URL on Kafka), then packing a ZIP
 * with the cover page, {@code users.json}, the parts and a manifest with the
 * sha256 of each. The ZIP lives in the export bucket for 7 days and only the
 * person it belongs to can download it, after a strong confirmation.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.CouplingBetweenObjects",
        "PMD.GodClass", "PMD.AvoidLiteralsInIfCondition", "PMD.ExcessiveImports", "PMD.TooManyFields"})
@Service
public class AccessExportService {

    /** Days the ZIP stays available. */
    public static final int RETENTION_DAYS = 7;

    /** Largest part a service may upload. */
    public static final int MAX_PART_BYTES = 20 * 1024 * 1024;

    /** Name of this service among the expected ones. */
    private static final String SELF = "users";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Object storage. */
    private final PrivacyObjectStore store;

    /** Part of this service. */
    private final UsersDataExporter usersData;

    /** Cover page. */
    private final ExportCoverPage cover;

    /** Request lifecycle. */
    private final DataRequestService lifecycle;

    /** Requests. */
    private final DataRequestRepository requests;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Notices to the person. */
    private final PrivacyNotifier notifier;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Privacy profile of the institution. */
    private final PrivacyProfileService profiles;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /** Bucket of the exports. */
    private final String bucket;

    /**
     * @param jdbcTemplate JDBC access
     * @param objectStore  object storage
     * @param exporter     part of this service
     * @param coverPage    cover page
     * @param lifecycleService request lifecycle
     * @param repository   requests
     * @param publisher    events
     * @param notifierBean notices to the person
     * @param auditService audit chains
     * @param strong       strong confirmation
     * @param profileService privacy profile
     * @param transactions transaction manager
     * @param systemClock  clock
     * @param exportsBucket bucket of the exports
     */
    public AccessExportService(JdbcTemplate jdbcTemplate, PrivacyObjectStore objectStore,
                               UsersDataExporter exporter, ExportCoverPage coverPage,
                               DataRequestService lifecycleService, DataRequestRepository repository,
                               PrivacyEventPublisher publisher, PrivacyNotifier notifierBean,
                               PrivacyAuditService auditService, PrivacyStrongConfirmation strong,
                               PrivacyProfileService profileService, PlatformTransactionManager transactions,
                               Clock systemClock,
                               @Value("${users.privacy.exports.bucket:users-privacy-exports}")
                               String exportsBucket) {
        this.jdbc = jdbcTemplate;
        this.store = objectStore;
        this.usersData = exporter;
        this.cover = coverPage;
        this.lifecycle = lifecycleService;
        this.requests = repository;
        this.events = publisher;
        this.notifier = notifierBean;
        this.audit = auditService;
        this.confirmation = strong;
        this.profiles = profileService;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
        this.bucket = exportsBucket;
    }

    /**
     * Opens the export of an APPROVED ACCESS request and builds the part of
     * this service; the ZIP is packed as soon as every expected service
     * delivered its part.
     *
     * @param request the request
     * @param actorId the resolver executing it
     * @return the request after the execution started
     */
    public DataRequest execute(DataRequest request, UUID actorId) {
        if (request.type() != DataRequestType.ACCESS || request.status() != DataRequestStatus.APPROVED) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_INVALID_STATE, "Invalid state",
                    "The export does not apply in this state.", Map.of("status", request.status().name()));
        }
        UUID executionId = UUID.randomUUID();
        transaction.executeWithoutResult(tx -> {
            List<String> expected = new ArrayList<>(jdbc.queryForList("SELECT service FROM "
                    + "privacy_expected_services WHERE enabled = TRUE AND integrated = TRUE ORDER BY service",
                    String.class));
            if (!expected.contains(SELF)) {
                expected.add(0, SELF);
            }
            jdbc.update("INSERT INTO privacy_executions (id, data_request_id, user_id, scope_key, type, status, "
                    + "expected_services, opened_by, opened_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    executionId.toString(), request.id().toString(), request.userId().toString(),
                    request.scopeKey(), request.type().name(), "OPEN", String.join(",", expected),
                    actorId.toString(), now());
            lifecycle.advance(request, DataRequestAction.EXECUTE, actorId, "EXECUTION_STARTED");
            audit.action(DataRequestService.chainScope(request), "EXPORT_STARTED", actorId, request.userId(),
                    request.number(), "services=" + expected.size(), null);
            if (expected.size() > 1) {
                Map<String, Object> payload = new HashMap<>();
                payload.put("execution_id", executionId.toString());
                payload.put("user_id", request.userId().toString());
                payload.put("request_id", request.id().toString());
                payload.put("institution_id", request.scopeKey());
                events.publish("DATA_ACCESS_REQUESTED", request.userId(), request.organizationId(), payload);
            }
        });
        storePart(executionId, SELF, usersData.export(request.userId()));
        finishIfComplete(executionId);
        return requests.find(request.id()).orElseThrow();
    }

    /**
     * Stores the part a service uploaded. The part is validated as JSON by
     * the caller; here only the size and the sha256 are recorded.
     *
     * @param executionId the export execution
     * @param service     who uploads (checked against the expected services by the caller)
     * @param content     the part
     */
    public void receivePart(UUID executionId, String service, byte[] content) {
        if (content.length > MAX_PART_BYTES) {
            throw ApiException.validation("The part is too large");
        }
        storePart(executionId, service, content);
        finishIfComplete(executionId);
    }

    /**
     * @param executionId an execution
     * @return the services it waits for, or empty when it is not an open export
     */
    public java.util.Optional<List<String>> expectedServices(UUID executionId) {
        List<String> rows = jdbc.queryForList("SELECT expected_services FROM privacy_executions WHERE id = ? "
                + "AND type = 'ACCESS' AND status = 'OPEN'", String.class, executionId.toString());
        return rows.isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(List.of(rows.get(0).split(",")));
    }

    private void storePart(UUID executionId, String service, byte[] content) {
        String key = "parts/" + executionId + "/" + service + ".json";
        store.put(bucket, key, content, "application/json");
        jdbc.update("INSERT INTO privacy_export_parts (execution_id, service, object_key, sha256, size_bytes, "
                + "stored_at) VALUES (?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE object_key = VALUES(object_key), "
                + "sha256 = VALUES(sha256), size_bytes = VALUES(size_bytes), stored_at = VALUES(stored_at)",
                executionId.toString(), service, key, sha256(content), content.length, now());
    }

    private void finishIfComplete(UUID executionId) {
        Map<String, Object> execution = jdbc.queryForMap("SELECT * FROM privacy_executions WHERE id = ?",
                executionId.toString());
        if (!"OPEN".equals(execution.get("status"))) {
            return;
        }
        List<String> expected = List.of(((String) execution.get("expected_services")).split(","));
        List<Map<String, Object>> parts = jdbc.queryForList("SELECT service, object_key, sha256, size_bytes "
                + "FROM privacy_export_parts WHERE execution_id = ? ORDER BY service", executionId.toString());
        if (!parts.stream().map(p -> (String) p.get("service")).toList().containsAll(expected)) {
            return;
        }
        DataRequest request = requests.find(UUID.fromString((String) execution.get("data_request_id")))
                .orElseThrow();
        byte[] zip = pack(request, parts);
        String key = "exports/" + request.id() + ".zip";
        store.put(bucket, key, zip, "application/zip");
        transaction.executeWithoutResult(tx -> {
            LocalDateTime now = now();
            // Whoever closes the execution first packs the export; a concurrent last upload does nothing.
            if (jdbc.update("UPDATE privacy_executions SET status = 'COMPLETED', closed_at = ? WHERE id = ? "
                    + "AND status = 'OPEN'", now, executionId.toString()) == 0) {
                return;
            }
            jdbc.update("INSERT INTO privacy_exports (data_request_id, execution_id, object_key, sha256, "
                    + "size_bytes, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?)", request.id().toString(),
                    executionId.toString(), key, sha256(zip), zip.length, now, now.plusDays(RETENTION_DAYS));
            DataRequest confirmed = lifecycle.advance(request, DataRequestAction.CONFIRM_ALL, null,
                    "CONFIRMED_BY_ALL");
            Map<String, Object> extra = new HashMap<>();
            extra.put("export_available_days", RETENTION_DAYS);
            notifier.notifyPerson(confirmed, PrivacyEventTypes.REQUEST_COMPLETED, extra);
            lifecycle.advance(confirmed, DataRequestAction.INFORM, null, "INFORMED");
            Map<String, Object> payload = new HashMap<>();
            payload.put("execution_id", executionId.toString());
            payload.put("user_id", request.userId().toString());
            payload.put("request_id", request.id().toString());
            events.publish("DATA_ACCESS_COMPLETED", request.userId(), request.organizationId(), payload);
            audit.action(DataRequestService.chainScope(request), "EXPORT_COMPLETED", null, request.userId(),
                    request.number(), "bytes=" + zip.length, null);
        });
    }

    private byte[] pack(DataRequest request, List<Map<String, Object>> parts) {
        ProfileResponse profile = profiles.get(request.scopeKey());
        String notice = profile == null ? null : PrivacyProfileService.aaipNotice(profile);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        List<Map<String, Object>> manifest = new ArrayList<>();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            byte[] coverPage = cover.render(request.locale(), notice, request.number())
                    .getBytes(StandardCharsets.UTF_8);
            add(zip, "README.txt", coverPage, manifest);
            for (Map<String, Object> part : parts) {
                String service = (String) part.get("service");
                byte[] content = store.get(bucket, (String) part.get("object_key")).orElseThrow();
                add(zip, SELF.equals(service) ? "users.json" : "parts/" + service + ".json", content, manifest);
            }
            byte[] manifestJson = ("{\"request\":\"" + request.number() + "\",\"files\":["
                    + String.join(",", manifest.stream().map(f -> "{\"name\":\"" + f.get("name")
                            + "\",\"sha256\":\"" + f.get("sha256") + "\",\"bytes\":" + f.get("bytes") + "}")
                            .toList()) + "]}").getBytes(StandardCharsets.UTF_8);
            add(zip, "manifest.json", manifestJson, null);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot pack the export", e);
        }
        return bytes.toByteArray();
    }

    private static void add(ZipOutputStream zip, String name, byte[] content,
                            List<Map<String, Object>> manifest) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
        if (manifest != null) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("name", name);
            entry.put("sha256", sha256(content));
            entry.put("bytes", content.length);
            manifest.add(entry);
        }
    }

    /**
     * Returns the ZIP to the person it belongs to and records the download.
     *
     * @param personId  the caller
     * @param requestId the ACCESS request
     * @param confirmed password and second factor
     * @return the ZIP bytes
     */
    public byte[] download(UUID personId, UUID requestId, Confirmation confirmed) {
        DataRequest request = requests.find(requestId).filter(r -> r.userId().equals(personId))
                .orElseThrow(() -> ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND,
                        "Not found", "The request does not exist.", Map.of()));
        confirmation.require(personId, request.scopeKey(), confirmed, null);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT object_key, expires_at FROM privacy_exports "
                + "WHERE data_request_id = ? AND deleted_at IS NULL AND expires_at > ?", requestId.toString(), now());
        byte[] zip = rows.isEmpty() ? null
                : store.get(bucket, (String) rows.get(0).get("object_key")).orElse(null);
        if (zip == null) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                    "The export is not available.", Map.of());
        }
        transaction.executeWithoutResult(tx -> {
            jdbc.update("UPDATE privacy_exports SET downloaded_at = ? WHERE data_request_id = ?", now(),
                    requestId.toString());
            audit.access(DataRequestService.chainScope(request), "EXPORT_DOWNLOADED", personId, personId,
                    request.number());
        });
        return zip;
    }

    /**
     * Deletes the exports past their 7 days (the ZIP and its parts).
     *
     * @return how many exports were deleted
     */
    public int deleteExpired() {
        List<Map<String, Object>> due = jdbc.queryForList("SELECT data_request_id, execution_id, object_key "
                + "FROM privacy_exports WHERE expires_at <= ? AND deleted_at IS NULL", now());
        for (Map<String, Object> export : due) {
            store.delete(bucket, (String) export.get("object_key"));
            for (String key : jdbc.queryForList("SELECT object_key FROM privacy_export_parts WHERE "
                    + "execution_id = ?", String.class, export.get("execution_id"))) {
                store.delete(bucket, key);
            }
            jdbc.update("UPDATE privacy_exports SET deleted_at = ? WHERE data_request_id = ?", now(),
                    export.get("data_request_id"));
        }
        return due.size();
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
