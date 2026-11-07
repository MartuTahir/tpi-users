package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.controllers.AssetController;
import ar.edu.utn.frc.tup.p4.usersservice.users.controllers.PublicAssetController;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetSweeper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** The release gate keeps asset behavior and routes disabled by default. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AssetsDisabledIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort
    int port;
    @Autowired
    ApplicationContext context;

    @Test
    void noAssetBeansOrPresignerExistWhenTheGateIsOff() {
        assertThat(context.getBeansOfType(AssetService.class)).isEmpty();
        assertThat(context.getBeansOfType(AssetController.class)).isEmpty();
        assertThat(context.getBeansOfType(PublicAssetController.class)).isEmpty();
        assertThat(context.getBeansOfType(AssetSweeper.class)).isEmpty();
        assertThat(context.containsBean("assetsPresigner")).isFalse();
    }

    @Test
    void noAssetRouteExistsWhenTheGateIsOff() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> read = http.send(HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/users/public/assets/" + "d".repeat(64)))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> write = http.send(HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + port + "/api/users/assets/upload-url"))
                .header("Content-Type", "application/json")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_ID, "roadmap-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.assets.write")
                .POST(HttpRequest.BodyPublishers.ofString("{\"content_type\":\"image/png\",\"size\":1}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(read.statusCode()).isEqualTo(404);
        assertThat(write.statusCode()).isEqualTo(404);
    }
}
