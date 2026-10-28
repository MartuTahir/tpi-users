package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AvatarService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The avatar flow against a REAL Garage (the S3-compatible store used in
 * production): presigned PUT and GET, signed Content-Type and Content-Length,
 * head-object verification and cleanup. A mock cannot tell us whether Garage
 * accepts the SDK's signatures, which is the part that breaks in practice.
 */
class AvatarStorageIT extends AbstractIntegrationTest {

    private static final String BUCKET = "users-avatars";
    private static final String CONFIG = """
            metadata_dir="/var/lib/garage/meta"
            data_dir="/var/lib/garage/data"
            db_engine="sqlite"
            replication_factor=1
            rpc_bind_addr="[::]:3901"
            rpc_public_addr="127.0.0.1:3901"
            [s3_api]
            s3_region="garage"
            api_bind_addr="[::]:3900"
            [admin]
            api_bind_addr="[::]:3903"
            """;
    /** Throwaway test secrets; the container lives for this JVM only. */
    private static final GenericContainer<?> GARAGE = new GenericContainer<>("dxflrs/garage:v2.3.0")
            .withExposedPorts(3900, 3901)
            .withEnv("GARAGE_RPC_SECRET", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
            .withEnv("GARAGE_ADMIN_TOKEN", "test-admin-token")
            .withEnv("GARAGE_METRICS_TOKEN", "test-metrics-token")
            .withCopyToContainer(Transferable.of(CONFIG), "/etc/garage.toml")
            .waitingFor(Wait.forListeningPort());
    private static String accessKey;
    private static String secretKey;

    static {
        GARAGE.start();
        try {
            // S3 can listen and the local node id can exist before the RPC server is ready.
            await().pollInSameThread().atMost(Duration.ofSeconds(30))
                    .until(() -> GARAGE.execInContainer("/garage", "status").getExitCode() == 0);
            String nodeId = null;
            for (int attempt = 0; nodeId == null && attempt < 30; attempt++) {
                var out = GARAGE.execInContainer("/garage", "node", "id", "-q");
                if (out.getExitCode() == 0 && out.getStdout().contains("@")) {
                    nodeId = out.getStdout().trim().split("@")[0];
                } else {
                    Thread.sleep(1000);
                }
            }
            if (nodeId == null) {
                throw new IllegalStateException("Garage did not report its node id");
            }
            awaitRpcReady();
            garage("layout", "assign", "-z", "tpi", "-c", "1G", nodeId);
            garage("layout", "apply", "--version", "1");
            garage("bucket", "create", BUCKET);
            String key = garage("key", "create", "users-service");
            accessKey = field(key, "Key ID:");
            secretKey = field(key, "Secret key:");
            garage("bucket", "allow", "--read", "--write", BUCKET, "--key", "users-service");
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("Could not prepare Garage", e);
        }
    }

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry r) {
        String endpoint = "http://" + GARAGE.getHost() + ":" + GARAGE.getMappedPort(3900);
        r.add("users.storage.endpoint", () -> endpoint);
        r.add("users.storage.public-endpoint", () -> endpoint);
        r.add("users.storage.bucket", () -> BUCKET);
        r.add("users.storage.access-key", () -> accessKey);
        r.add("users.storage.secret-key", () -> secretKey);
    }

    @Autowired AvatarService avatars;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired S3Client s3;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void uploads_confirms_reads_back_and_replaces_the_previous_avatar() throws Exception {
        UUID id = persistUser();
        byte[] first = image("png", 1000, 1);
        String firstPending = upload(id, "image/png", first);
        avatars.confirm(id, firstPending);

        var me = userService.me(id);
        String firstKey = promotedKeyOf(firstPending);
        assertThat(me.avatarRef()).isEqualTo(firstKey);
        assertThat(exists(firstPending)).as("promote removes the pending object").isFalse();
        HttpResponse<byte[]> read = http.send(
                HttpRequest.newBuilder(URI.create(me.avatarUrl())).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(read.body()).isEqualTo(first);

        String secondPending = upload(id, "image/jpeg", image("jpg", 500, 2));
        avatars.confirm(id, secondPending);
        String secondKey = promotedKeyOf(secondPending);

        assertThat(users.findById(id).orElseThrow().getAvatarRef()).isEqualTo(secondKey);
        assertThat(exists(firstKey)).as("the previous avatar is removed").isFalse();
        assertThat(exists(secondKey)).isTrue();

        avatars.delete(id);
        assertThat(users.findById(id).orElseThrow().getAvatarRef()).isNull();
        assertThat(exists(secondKey)).isFalse();
    }

    @Test
    void reusing_the_presigned_url_after_confirm_does_not_touch_the_live_avatar() throws Exception {
        UUID id = persistUser();
        byte[] original = image("png", 1000, 5);
        AvatarUploadResponse ticket = avatars.requestUpload(id, "image/png", original.length);
        assertThat(put(ticket.url(), "image/png", original).statusCode()).isEqualTo(200);
        avatars.confirm(id, ticket.key());
        String liveKey = users.findById(id).orElseThrow().getAvatarRef();

        // The presigned URL is still inside its 1-minute window, but confirm() already
        // promoted and deleted the pending object underneath it: re-uploading just recreates
        // an abandoned pending/ object (left for the bucket's lifecycle rule) and never
        // reaches the live avatar at its own, different key.
        assertThat(put(ticket.url(), "image/png", bytes(1000, 6)).statusCode()).isEqualTo(200);

        HttpResponse<byte[]> read = http.send(
                HttpRequest.newBuilder(URI.create(userService.me(id).avatarUrl())).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(read.body()).isEqualTo(original);
        assertThat(exists(liveKey)).isTrue();
    }

    @Test
    void a_put_with_a_different_content_type_than_the_signed_one_is_rejected() throws Exception {
        AvatarUploadResponse ticket = avatars.requestUpload(persistUser(), "image/png", 100);

        HttpResponse<String> r = put(ticket.url(), "text/html", bytes(100, 3));

        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(exists(ticket.key())).isFalse();
    }

    @Test
    void a_put_with_a_different_size_than_the_signed_one_is_rejected() throws Exception {
        AvatarUploadResponse ticket = avatars.requestUpload(persistUser(), "image/png", 100);

        HttpResponse<String> r = put(ticket.url(), "image/png", bytes(200, 3));

        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(exists(ticket.key())).isFalse();
    }

    @Test
    void an_oversize_object_uploaded_directly_is_rejected_and_removed_on_confirm() {
        UUID id = persistUser();
        String key = "pending/" + id + "/" + UUID.randomUUID() + ".png";
        s3.putObject(PutObjectRequest.builder().bucket(BUCKET).key(key).contentType("image/png").build(),
                RequestBody.fromBytes(new byte[5 * 1024 * 1024 + 1]));

        assertThatThrownBy(() -> avatars.confirm(id, key)).isInstanceOf(ApiException.class)
                .hasMessageContaining("too large");

        assertThat(exists(key)).isFalse();
        assertThat(users.findById(id).orElseThrow().getAvatarRef()).isNull();
    }

    @Test
    void an_object_with_a_type_that_does_not_match_the_key_is_rejected_and_removed() {
        UUID id = persistUser();
        String key = "pending/" + id + "/" + UUID.randomUUID() + ".png";
        s3.putObject(PutObjectRequest.builder().bucket(BUCKET).key(key).contentType("text/html").build(),
                RequestBody.fromBytes(bytes(50, 4)));

        assertThatThrownBy(() -> avatars.confirm(id, key)).isInstanceOf(ApiException.class);

        assertThat(exists(key)).isFalse();
    }

    @Test
    void an_upload_whose_bytes_are_not_the_declared_image_is_rejected_and_removed() throws Exception {
        UUID id = persistUser();
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.US_ASCII);
        // Type and size match what was signed, so Garage accepts the PUT: only the
        // bytes give it away.
        String pending = upload(id, "image/png", html);

        assertThatThrownBy(() -> avatars.confirm(id, pending)).isInstanceOf(ApiException.class)
                .hasMessageContaining("not an allowed image type");

        assertThat(exists(pending)).isFalse();
        assertThat(exists(promotedKeyOf(pending))).as("the promoted copy is removed too").isFalse();
        assertThat(users.findById(id).orElseThrow().getAvatarRef()).isNull();
    }

    @Test
    void confirming_a_key_that_was_never_uploaded_is_rejected() {
        UUID id = persistUser();

        assertThatThrownBy(() -> avatars.confirm(id, "pending/" + id + "/" + UUID.randomUUID() + ".png"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("No uploaded avatar");
    }

    private static String promotedKeyOf(String pendingKey) {
        return "avatars/" + pendingKey.substring("pending/".length());
    }

    private String upload(UUID id, String type, byte[] body) throws IOException, InterruptedException {
        AvatarUploadResponse ticket = avatars.requestUpload(id, type, body.length);
        HttpResponse<String> r = put(ticket.url(), type, body);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return ticket.key();
    }

    private HttpResponse<String> put(String url, String type, byte[] body) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", type)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private boolean exists(String key) {
        try {
            s3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    private UUID persistUser() {
        User u = User.create("Ana", "Perez", "storage-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(u).getId();
    }

    /** {@link #bytes} that start with the real signature of {@code ext}, as confirm() demands. */
    private static byte[] image(String ext, int length, int seed) {
        byte[] magic = switch (ext) {
            case "png" -> new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
            case "jpg" -> new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
            default -> throw new IllegalArgumentException(ext);
        };
        byte[] b = bytes(length, seed);
        System.arraycopy(magic, 0, b, 0, magic.length);
        return b;
    }

    private static byte[] bytes(int length, int seed) {
        byte[] b = new byte[length];
        for (int i = 0; i < length; i++) {
            b[i] = (byte) (i * 31 + seed);
        }
        return b;
    }

    private static String garage(String... args) throws IOException, InterruptedException {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "/garage";
        System.arraycopy(args, 0, cmd, 1, args.length);
        var out = GARAGE.execInContainer(cmd);
        if (out.getExitCode() != 0) {
            throw new IllegalStateException("garage " + String.join(" ", args) + " failed: " + out.getStderr());
        }
        return out.getStdout();
    }

    private static void awaitRpcReady() throws IOException, InterruptedException {
        String lastError = "Garage RPC did not become ready";
        for (int attempt = 0; attempt < 30; attempt++) {
            var out = GARAGE.execInContainer("/garage", "status");
            if (out.getExitCode() == 0) {
                return;
            }
            lastError = out.getStderr();
            Thread.sleep(1000);
        }
        throw new IllegalStateException(lastError);
    }

    private static String field(String output, String label) {
        return output.lines().filter(l -> l.trim().startsWith(label))
                .map(l -> l.substring(l.indexOf(':') + 1).trim()).findFirst().orElseThrow();
    }
}
