package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.evidence.EvidenceService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Evidence of a request: upload, type and size checks, no metadata, attach, download with an elevation. */
@TestPropertySource(properties = "users.privacy.evidence.max-bytes=4096")
class EvidenceIT extends AbstractPrivacyIT {

    private static final String BUCKET = "users-privacy-evidence";

    @Autowired InMemoryPrivacyStore.Memory store;
    @Autowired EvidenceService evidence;

    private record Reply(int status, JsonNode body) { }

    private static byte[] png() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    /** A JPEG carrying an EXIF block, built by hand: marker FFE1, length, "Exif", padding. */
    private static byte[] jpegWithExif() throws Exception {
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", plain);
        byte[] image = plain.toByteArray();
        byte[] exif = "Exif\0\0GPS-SECRET-LOCATION".getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(image, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write((exif.length + 2) >> 8);
        out.write((exif.length + 2) & 0xFF);
        out.write(exif);
        out.write(image, 2, image.length - 2);
        return out.toByteArray();
    }

    private Reply upload(String path, User caller, byte[] content, String name, Map<String, String> fields)
            throws Exception {
        String boundary = "----evidence" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (Map.Entry<String, String> field : fields.entrySet()) {
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                    + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.getId().toString())
                .header(IdentityHeaders.USER_ROLES, caller.getRole().name())
                .header(IdentityHeaders.SESSION_ID, "session-" + caller.getId())
                .header(IdentityHeaders.ORGANIZATION_ID, caller.getOrganizationId().toString())
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request,
                HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body().isBlank() ? json.createObjectNode()
                : json.readTree(response.body()));
    }

    private String own(User person, byte[] content) throws Exception {
        Reply reply = upload("/api/users/me/data-requests/evidence", person, content, "proof.png", Map.of());
        assertThat(reply.status()).isEqualTo(200);
        return reply.body().path("evidence_id").asText();
    }

    private String erasureWith(User person, String evidenceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "ERASURE");
        body.put("reason", "leaving");
        body.put("evidence_ids", List.of(evidenceId));
        Resp created = call("POST", "/api/users/me/data-requests", person, withConfirmation(body));
        assertThat(created.status()).isEqualTo(201);
        return created.body().path("id").asText();
    }

    private HttpResponse<byte[]> rawGet(String path, User caller) throws Exception {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.getId().toString())
                .header(IdentityHeaders.USER_ROLES, caller.getRole().name())
                .header(IdentityHeaders.SESSION_ID, "session-" + caller.getId())
                .header(IdentityHeaders.ORGANIZATION_ID, caller.getOrganizationId().toString()).GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void only_pdf_jpeg_and_png_within_the_limit_are_accepted() throws Exception {
        Organization org = organization("evid-a");
        User person = person(org, Role.STUDENT);
        String path = "/api/users/me/data-requests/evidence";

        Reply text = upload(path, person, "hello".getBytes(StandardCharsets.UTF_8), "proof.png", Map.of());
        Reply pdf = upload(path, person, "%PDF-1.4 minimal".getBytes(StandardCharsets.UTF_8), "doc.pdf", Map.of());
        byte[] big = new byte[5000];
        System.arraycopy(png(), 0, big, 0, 8);
        Reply large = upload(path, person, big, "big.png", Map.of());

        assertThat(text.status()).isEqualTo(415);
        assertThat(text.body().path("code").asText()).isEqualTo("USERS_EVIDENCE_TYPE_NOT_ALLOWED");
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(large.status()).isEqualTo(413);
        assertThat(large.body().path("code").asText()).isEqualTo("USERS_EVIDENCE_TOO_LARGE");
    }

    @Test
    void an_image_is_stored_without_its_metadata_under_pending() throws Exception {
        Organization org = organization("evid-b");
        User person = person(org, Role.STUDENT);

        String id = own(person, jpegWithExif());

        String key = "pending/" + person.getId() + "/" + id;
        assertThat(store.has(BUCKET, key)).isTrue();
        byte[] stored = store.get(BUCKET, key).orElseThrow();
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("Exif")
                .doesNotContain("GPS-SECRET");
        assertThat(ImageIO.read(new ByteArrayInputStream(stored))).isNotNull();
    }

    @Test
    void naming_the_evidence_attaches_it_to_the_request_and_only_once() throws Exception {
        Organization org = organization("evid-c");
        User person = person(org, Role.STUDENT);
        User other = person(org, Role.STUDENT);
        String id = own(person, png());
        String foreign = own(other, png());

        String requestId = erasureWith(person, id);

        assertThat(store.has(BUCKET, "pending/" + person.getId() + "/" + id)).isFalse();
        assertThat(store.has(BUCKET, "requests/" + requestId + "/" + id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM privacy_evidence WHERE id = ?", String.class, id))
                .isEqualTo("ATTACHED");
        Map<String, Object> reuse = new LinkedHashMap<>();
        reuse.put("type", "ACCESS");
        reuse.put("evidence_ids", List.of(id));
        Resp again = call("POST", "/api/users/me/data-requests", person, withConfirmation(reuse));
        assertThat(again.status()).isEqualTo(404);
        assertThat(again.code()).isEqualTo("USERS_EVIDENCE_NOT_FOUND");
        reuse.put("evidence_ids", List.of(foreign));
        assertThat(call("POST", "/api/users/me/data-requests", person, withConfirmation(reuse)).code())
                .isEqualTo("USERS_EVIDENCE_NOT_FOUND");
        reuse.put("evidence_ids", List.of(UUID.randomUUID().toString()));
        assertThat(call("POST", "/api/users/me/data-requests", person, withConfirmation(reuse)).status())
                .isEqualTo(404);
    }

    @Test
    void a_rectification_item_can_carry_the_evidence() throws Exception {
        Organization org = organization("evid-d");
        User person = person(org, Role.STUDENT);
        String id = own(person, png());
        Map<String, String> item = new HashMap<>();
        item.put("data_key", "users.identity");
        item.put("field_name", "first_names");
        item.put("new_value", "Nuevo");
        item.put("evidence_ref", id);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "RECTIFICATION");
        body.put("items", List.of(item));

        Resp created = call("POST", "/api/users/me/data-requests", person, withConfirmation(body));

        assertThat(created.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT data_request_id FROM privacy_evidence WHERE id = ?", String.class, id))
                .isEqualTo(created.body().path("id").asText());
    }

    @Test
    void administrators_download_it_only_with_an_elevation_and_inside_their_scope() throws Exception {
        Organization org = organization("evid-e");
        User person = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        User stranger = person(organization("evid-f"), Role.ADMIN);
        byte[] original = png();
        String id = own(person, original);
        String requestId = erasureWith(person, id);
        String path = "/api/users/admin/privacy/data-requests/" + requestId + "/evidence";

        Resp listed = call("GET", path, admin, null);
        assertThat(listed.body().toString()).contains(id);
        assertThat(rawGet(path + "/" + id, admin).statusCode()).isEqualTo(403);
        call("POST", "/api/users/admin/privacy/elevation", admin, withConfirmation(Map.of()));
        HttpResponse<byte[]> file = rawGet(path + "/" + id, admin);

        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(file.headers().firstValue("Content-Type").orElse("")).startsWith("image/png");
        assertThat(ImageIO.read(new ByteArrayInputStream(file.body()))).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_access_log WHERE action = 'EVIDENCE_READ' "
                + "AND actor_id = ? AND subject_user_id = ?", Integer.class, admin.getId().toString(),
                person.getId().toString())).isEqualTo(1);
        assertThat(rawGet(path + "/" + id, stranger).statusCode()).isEqualTo(404);
        assertThat(rawGet(path, person).statusCode()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void staff_upload_on_behalf_of_a_person_of_their_organization_for_an_intake() throws Exception {
        Organization org = organization("evid-g");
        User person = person(org, Role.STUDENT);
        User staff = person(org, Role.ADMIN);
        User stranger = person(organization("evid-h"), Role.ADMIN);
        String path = "/api/users/staff/privacy/data-requests/evidence";

        Reply refused = upload(path, stranger, png(), "p.png", Map.of("user_id", person.getId().toString()));
        Reply accepted = upload(path, staff, png(), "p.png", Map.of("user_id", person.getId().toString()));

        assertThat(refused.status()).isEqualTo(404);
        assertThat(accepted.status()).isEqualTo(200);
        String id = accepted.body().path("evidence_id").asText();
        Map<String, Object> intake = new LinkedHashMap<>();
        intake.put("user_id", person.getId().toString());
        intake.put("type", "ERASURE");
        intake.put("reason", "written request");
        intake.put("evidence_ids", List.of(id));
        Resp logged = call("POST", "/api/users/staff/privacy/data-requests", staff, withConfirmation(intake));
        assertThat(logged.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT status FROM privacy_evidence WHERE id = ?", String.class, id))
                .isEqualTo("ATTACHED");
    }

    @Test
    void unclaimed_files_are_swept_and_the_evidence_goes_with_the_sealed_identity() throws Exception {
        Organization org = organization("evid-i");
        User person = person(org, Role.STUDENT);
        String id = own(person, png());
        jdbc.update("UPDATE privacy_evidence SET created_at = DATE_SUB(NOW(6), INTERVAL 2 DAY) WHERE id = ?", id);

        evidence.sweepPending();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_evidence WHERE id = ?", Integer.class, id))
                .isZero();
        assertThat(store.has(BUCKET, "pending/" + person.getId() + "/" + id)).isFalse();

        String attached = own(person, png());
        erasureWith(person, attached);
        jdbc.update("INSERT INTO user_identity_sealed (user_id, scope_key, ciphertext, nonce, key_version, "
                + "retain_until, sealed_at) VALUES (?, ?, ?, ?, 1, DATE_SUB(NOW(6), INTERVAL 1 DAY), NOW(6))",
                person.getId().toString(), org.getId().toString(), new byte[] {1}, new byte[12]);
        User superAdmin = superAdmin();
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", "SWEEP");
        call("POST", "/api/users/platform/privacy/retention-sweeps", superAdmin, (UUID) null,
                Map.of("dry_run", false, "confirmation", confirmation));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_evidence WHERE id = ?", Integer.class,
                attached)).isZero();
    }
}
