package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.AssetProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.support.GarageFixture;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetSweeper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end asset upload/confirm/read checks against a real Garage instance. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AssetStorageIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String BUCKET = "users-assets";
    private static final GarageFixture GARAGE = GarageFixture.start(BUCKET);
    private static final ObjectMapper JSON = new ObjectMapper();

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("users.assets.enabled", () -> "true");
        registry.add("users.assets.sweep-enabled", () -> "false");
        registry.add("users.assets.pending-retention", () -> "PT-1S");
        registry.add("users.assets.bucket", () -> BUCKET);
        registry.add("users.assets.upload-endpoint", GARAGE::endpoint);
        registry.add("users.storage.endpoint", GARAGE::endpoint);
        registry.add("users.storage.public-endpoint", GARAGE::endpoint);
        registry.add("users.storage.access-key", GARAGE::accessKey);
        registry.add("users.storage.secret-key", GARAGE::secretKey);
    }

    @LocalServerPort
    int port;
    @Autowired
    S3Client s3;
    @Autowired
    @Qualifier("s3Presigner")
    S3Presigner avatarPresigner;
    @Autowired
    @Qualifier("assetsPresigner")
    S3Presigner assetsPresigner;
    @Autowired
    AssetProperties assetProperties;
    @Autowired
    StorageProperties storageProperties;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void uploadsConfirmsReadsBackAndDeduplicatesTheSameBytes() throws Exception {
        byte[] bytes = png(5000, 1);
        String firstKey = upload("roadmap-service", bytes);
        JsonNode first = JSON.readTree(confirm("roadmap-service", firstKey).body());
        String hash = first.get("hash").asText();
        assertThat(hash).isEqualTo(sha256(bytes));
        assertThat(exists(firstKey)).isFalse();

        String secondKey = upload("market-service", bytes);
        JsonNode second = JSON.readTree(confirm("market-service", secondKey).body());
        assertThat(exists(secondKey)).isFalse();
        assertThat(second.get("hash").asText()).isEqualTo(hash);
        assertThat(second.get("size").asLong()).isEqualTo(bytes.length);
        assertThat(second.get("content_type").asText()).isEqualTo("image/png");
        assertThat(s3.listObjectsV2(builder -> builder.bucket(BUCKET).prefix("assets/" + hash))
                .contents()).singleElement().satisfies(object -> {
                    assertThat(object.key()).isEqualTo("assets/" + hash);
                    assertThat(object.size()).isEqualTo(bytes.length);
                });
        HttpResponse<byte[]> read = read(hash);
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(read.body()).isEqualTo(bytes);
        assertThat(read.headers().firstValue("Content-Type")).hasValue("image/png");
        assertThat(read.headers().firstValue("Content-Length")).hasValue(Integer.toString(bytes.length));
        assertThat(read.headers().firstValue("Cache-Control"))
                .hasValue("public, max-age=31536000, immutable");
        assertThat(read.headers().firstValue("ETag")).hasValue('"' + hash + '"');
    }

    @Test
    void overwrittenPendingBytesAreHashedFromTheBytesActuallyRead() throws Exception {
        byte[] original = png(1500, 2);
        byte[] replacement = png(1500, 3);
        JsonNode ticket = requestUpload("roadmap-service", original.length);
        put(ticket.get("url").asText(), "image/png", original);
        s3.putObject(builder -> builder.bucket(BUCKET).key(ticket.get("key").asText())
                        .contentType("image/png"), software.amazon.awssdk.core.sync.RequestBody.fromBytes(replacement));

        JsonNode result = JSON.readTree(confirm("roadmap-service", ticket.get("key").asText()).body());
        assertThat(result.get("hash").asText()).isEqualTo(sha256(replacement));
        assertThat(read(sha256(replacement)).body()).isEqualTo(replacement);
    }

    @Test
    void wrongLengthUnknownHashAndConditionalReadBehaveAsSpecified() throws Exception {
        JsonNode ticket = requestUpload("roadmap-service", 100);
        assertThat(put(ticket.get("url").asText(), "image/png", png(200, 4)).statusCode()).isEqualTo(403);
        String unknown = "e".repeat(64);
        HttpResponse<byte[]> missing = read(unknown);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(JSON.readTree(missing.body()).path("type").asText()).endsWith("asset-not-found");
        assertThat(read(unknown, "If-None-Match", '"' + unknown + '"').statusCode()).isEqualTo(404);
    }

    @Test
    void rejectsBytesThatDoNotMatchTheDeclaredTypeIncludingMalformedGlb() throws Exception {
        byte[] html = "<html>not-an-image</html>".getBytes(StandardCharsets.UTF_8);
        JsonNode pngTicket = requestUpload("roadmap-service", "image/png", html.length);
        assertThat(put(pngTicket.get("url").asText(), "image/png", html).statusCode()).isEqualTo(200);
        HttpResponse<String> pngConfirm = confirm("roadmap-service", pngTicket.get("key").asText());
        assertThat(pngConfirm.statusCode()).isEqualTo(400);
        assertThat(pngConfirm.body()).contains("invalid-asset");

        byte[] malformedGlb = new byte[20];
        malformedGlb[0] = 'g';
        malformedGlb[1] = 'l';
        malformedGlb[2] = 'T';
        malformedGlb[3] = 'F';
        malformedGlb[4] = 2;
        JsonNode glbTicket = requestUpload("roadmap-service", "model/gltf-binary", malformedGlb.length);
        assertThat(put(glbTicket.get("url").asText(), "model/gltf-binary", malformedGlb).statusCode())
                .isEqualTo(200);
        HttpResponse<String> glbConfirm = confirm("roadmap-service", glbTicket.get("key").asText());
        assertThat(glbConfirm.statusCode()).isEqualTo(400);
        assertThat(glbConfirm.body()).contains("invalid-asset");
    }

    @Test
    void mapsARealGarageQuotaRefusalTo507() throws Exception {
        byte[] bytes = png(5000, 6);
        String pendingKey = upload("roadmap-service", bytes);
        try {
            GARAGE.exec("bucket", "set-quotas", BUCKET, "--max-size", "1024B");
            HttpResponse<String> response = confirm("roadmap-service", pendingKey);
            assertThat(response.statusCode()).isEqualTo(507);
            assertThat(response.body()).contains("storage-quota-exceeded");
        } finally {
            GARAGE.exec("bucket", "set-quotas", BUCKET, "--max-size", "none");
            s3.deleteObject(builder -> builder.bucket(BUCKET).key(pendingKey));
        }
    }

    @Test
    void sweepsARealPendingObject() throws Exception {
        String pendingKey = upload("roadmap-service", png(500, 7));
        assertThat(exists(pendingKey)).isTrue();
        AssetSweeper sweeper = new AssetSweeper(assetProperties, storageProperties, s3,
                java.time.Clock.systemUTC());
        assertThat(sweeper.sweepOnce()).isEqualTo(1);
        assertThat(exists(pendingKey)).isFalse();
    }

    @Test
    void bothPresignersAreDistinctAndPublicReadsNeedNoIdentity() throws Exception {
        assertThat(avatarPresigner).isNotSameAs(assetsPresigner);
        byte[] bytes = png(500, 5);
        String hash = JSON.readTree(confirm("roadmap-service", upload("roadmap-service", bytes)).body())
                .get("hash").asText();
        assertThat(read(hash).statusCode()).isEqualTo(200);
    }

    @Test
    void scopedServiceCannotListTheBucketOrReuseAnUploadSignatureForListing() throws Exception {
        JsonNode ticket = requestUpload("roadmap-service", 100);
        URI upload = URI.create(ticket.get("url").asText());
        URI bucket = new URI(upload.getScheme(), upload.getAuthority(), "/" + BUCKET + "/", "list-type=2", null);
        HttpResponse<String> unsignedListing = http.send(HttpRequest.newBuilder(bucket).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(unsignedListing.statusCode()).isIn(400, 403);
        assertThat(unsignedListing.body()).contains("<Error>").doesNotContain("<ListBucketResult");

        URI signedListing = new URI(upload.getScheme(), upload.getAuthority(), "/" + BUCKET + "/",
                upload.getQuery() + "&list-type=2", null);
        HttpResponse<String> reusedSignature = http.send(HttpRequest.newBuilder(signedListing).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(reusedSignature.statusCode()).isIn(400, 403);
        assertThat(reusedSignature.body()).contains("<Error>").doesNotContain("<ListBucketResult");

        for (String path : new String[] {"/api/users/public/assets", "/api/users/assets",
                "/api/users/public/assets/" + "a".repeat(64) + "/metadata"}) {
            HttpResponse<String> serviceListing = http.send(HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + path))
                    .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                    .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                    .header(IdentityHeaders.SERVICE_ID, "roadmap-service")
                    .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.assets.write")
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(serviceListing.statusCode()).isIn(404, 405);
            assertThat(serviceListing.headers().firstValue("Content-Type"))
                    .hasValue("application/problem+json");
            assertThat(JSON.readTree(serviceListing.body()).path("type").asText()).endsWith("route-not-found");
        }
    }

    private JsonNode requestUpload(String serviceId, int size) throws Exception {
        return requestUpload(serviceId, "image/png", size);
    }

    private JsonNode requestUpload(String serviceId, String contentType, int size) throws Exception {
        HttpResponse<String> response = post("/api/users/assets/upload-url",
                "{\"content_type\":\"" + contentType + "\",\"size\":" + size + "}", serviceId);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private String upload(String serviceId, byte[] bytes) throws Exception {
        JsonNode ticket = requestUpload(serviceId, bytes.length);
        assertThat(put(ticket.get("url").asText(), "image/png", bytes).statusCode()).isEqualTo(200);
        return ticket.get("key").asText();
    }

    private HttpResponse<String> confirm(String serviceId, String key) throws Exception {
        return post("/api/users/assets/confirm", "{\"key\":\"" + key + "\"}", serviceId);
    }

    private HttpResponse<String> post(String path, String body, String serviceId) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_ID, serviceId)
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.assets.write")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> put(String url, String type, byte[] bytes) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", type)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> read(String hash, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/users/public/assets/" + hash)).GET();
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private boolean exists(String key) {
        try {
            s3.headObject(HeadObjectRequest.builder().bucket(BUCKET).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    private static byte[] png(int size, int seed) {
        byte[] bytes = new byte[size];
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(signature, 0, bytes, 0, signature.length);
        for (int i = signature.length; i < bytes.length; i++) {
            bytes[i] = (byte) (i * 31 + seed);
        }
        return bytes;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
