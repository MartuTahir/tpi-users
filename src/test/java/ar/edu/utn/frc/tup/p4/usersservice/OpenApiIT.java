package ar.edu.utn.frc.tup.p4.usersservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El spec de OpenAPI y la pantalla de Swagger UI se sirven de verdad.
 *
 * <p><b>Por que RANDOM_PORT y no el MOCK que hereda la clase base.</b> La mitad
 * de lo que se verifica aca son RECURSOS ESTATICOS (el webjar de Swagger UI),
 * y este servicio tiene dos flags que existen para que un 404 salga en
 * problem+json:
 *
 * <pre>
 * spring.web.resources.add-mappings: false
 * spring.mvc.throw-exception-if-no-handler-found: true
 * </pre>
 *
 * El primero NO es inocente para springdoc: {@code AbstractSwaggerConfigurer.
 * getSwaggerWebjarHandlerConfigs()} llama a {@code WebProperties.Resources.
 * isAddMappings()} y, si da false, devuelve un array VACIO — o sea que springdoc
 * se rinde y no registra los handlers del prefijo /webjars. Lo que salva la
 * pantalla es que {@code getSwaggerHandlerConfigs()}, el que sirve
 * {uiRootPath}/swagger-ui/**, NO mira ese flag y se registra igual.
 *
 * <p>Esa asimetria es exactamente lo que cubre {@link #los_recursos_estaticos_de_swagger_ui_se_sirven()}.
 * Si alguien "ordena" la config y toca alguno de los dos flags, o si springdoc
 * cambia de opinion en una version futura, esto se pone rojo. Sin este test el
 * sintoma seria una pantalla en blanco, que nadie asocia con un flag de
 * recursos estaticos puesto por el tema de los 404.
 *
 * <p>El cliente es el del JDK y no un TestRestTemplate: Boot 4 lo saco de
 * spring-boot-test y vive en un modulo aparte que este pom no trae. Sumar una
 * dependencia de test para cuatro GET no se justifica.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiIT extends AbstractIntegrationTest {

    @LocalServerPort int port;

    private static final String SPEC = "/api/users/public/v3/api-docs";
    private static final String UI = "/api/users/public/docs";
    private static final String UI_INDEX = "/api/users/public/swagger-ui/index.html";

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * TODAS las rutas del servicio. La lista esta a mano a proposito: si alguien
     * agrega un endpoint, springdoc lo detecta solo y este test NO se entera,
     * pero si alguien MUEVE un prefijo (el caso que duele: sacar la doc de
     * /api/users/public y dejarla invisible detras de nginx) se pone rojo.
     */
    private static final List<String> RUTAS = List.of(
            "/api/users/public/auth/login",
            "/api/users/public/auth/google",
            "/api/users/public/auth/2fa/alternate",
            "/api/users/public/auth/2fa/verify",
            "/api/users/public/auth/refresh",
            "/api/users/public/auth/token",
            "/api/users/public/auth/password/reset",
            "/api/users/public/auth/password/reset/secondary",
            "/api/users/public/auth/password/reset/confirm",
            "/api/users/public/platform/login",
            "/api/users/public/platform/google",
            "/api/users/public/platform/2fa/verify",
            "/api/users/public/platform/password/reset",
            "/api/users/public/organizations/{slug}",
            "/api/users/public/registration/student",
            "/api/users/public/registration/professor",
            "/api/users/public/registration/activate",
            "/api/users/public/registration/resend-activation",
            "/api/users/public/invitations/peek",
            "/api/users/public/invitations/register",
            "/api/users/public/invitations/verify-otp",
            "/api/users/public/invitations/resend-otp",
            "/api/users/public/invitations/avatar-upload",
            "/api/users/public/invitations/redeem",
            "/api/users/public/staff-invitations/peek",
            "/api/users/public/staff-invitations/register",
            "/api/users/public/staff-invitations/verify-otp",
            "/api/users/public/staff-invitations/resend-otp",
            "/api/users/public/legal/terms",
            "/api/users/auth/logout",
            "/api/users/auth/password/change",
            "/api/users/invitations",
            "/api/users/auth/assessment-tokens",
            "/api/users/auth/assessment-tokens/{attempt_id}",
            "/api/users/me",
            "/api/users/me/access-history",
            "/api/users/me/git-links",
            "/api/users/me/git-links/{provider}",
            "/api/users/me/git-links/{provider}/start",
            "/api/users/me/git-links/{provider}/callback",
            "/api/users/me/onboarding",
            "/api/users/profile/{id}",
            "/api/users/profile/mini/by-ids",
            "/api/users/profile/{id}/git-author",
            "/api/users",
            "/api/users/admin-contacts",
            "/api/users/admin/stats",
            "/api/users/{id}",
            "/api/users/{id}/access-history",
            "/api/users/{id}/role",
            "/api/users/whitelist",
            "/api/users/whitelist/{id}",
            "/api/users/whitelist/requests",
            "/api/users/whitelist/requests/{id}",
            "/api/users/staff-invitations/{id}",
            "/api/users/staff-invitations/{id}/resend",
            "/.well-known/jwks.json");

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return CLIENT.send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + path))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void el_spec_se_genera_y_tiene_todas_las_rutas() throws Exception {
        HttpResponse<String> res = get(SPEC);

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode paths = JSON.readTree(res.body()).get("paths");
        assertThat(paths).isNotNull();
        RUTAS.forEach(ruta -> assertThat(paths.has(ruta))
                .as("falta la ruta %s en el spec", ruta).isTrue());
    }

    @Test
    void profile_documents_the_dedicated_legajo_scope_and_field_limits() throws Exception {
        JsonNode operation = JSON.readTree(get(SPEC).body())
                .path("paths").path("/api/users/profile/{id}").path("get");

        assertThat(operation.path("description").asText()).contains("users.legajo.read");
        assertThat(operation.path("description").asText()).contains("email");
        assertThat(operation.path("description").asText()).contains("account_status");
    }

    @Test
    void account_directories_document_search_paging_and_legacy_organization_shape() throws Exception {
        JsonNode spec = JSON.readTree(get(SPEC).body());
        JsonNode organization = spec.path("paths").path("/api/users").path("get");
        JsonNode platform = spec.path("paths").path("/api/users/platform/accounts").path("get");

        assertThat(organization.path("parameters").toString()).contains("\"name\":\"q\"")
                .contains("\"name\":\"page\"").contains("\"name\":\"size\"");
        assertThat(organization.path("description").asText()).contains("Always paginated")
                .contains("total_elements").contains("role").contains("account status");
        assertThat(platform.path("parameters").toString()).contains("\"name\":\"q\"")
                .contains("\"name\":\"page\"").contains("\"name\":\"size\"");
        assertThat(platform.path("description").asText()).contains("first name")
                .contains("e-mail").contains("role").contains("status");
    }

    @Test
    void batch_mini_profile_documents_alternative_security_and_row_variants() throws Exception {
        JsonNode spec = JSON.readTree(get(SPEC).body());
        JsonNode operation = spec.path("paths").path("/api/users/profile/mini/by-ids").path("post");
        assertThat(operation.isMissingNode()).isFalse();

        JsonNode security = operation.path("security");
        assertThat(security).hasSize(2);
        assertThat(security.get(0).size()).isEqualTo(1);
        assertThat(security.get(1).size()).isEqualTo(1);
        assertThat(List.of(security.get(0).fieldNames().next(), security.get(1).fieldNames().next()))
                .containsExactlyInAnyOrder("cookieAuth", "serviceToken");

        JsonNode content = operation.path("responses").path("200").path("content");
        JsonNode responseSchema = content.elements().next().path("schema");
        JsonNode rowSchema = responseSchema.path("items");
        if (rowSchema.has("$ref")) {
            rowSchema = spec.at(rowSchema.path("$ref").asText().replace("#", ""));
        }
        JsonNode variants = rowSchema.path("oneOf");
        assertThat(variants).as("Expected row oneOf; response schema: %s", responseSchema.toPrettyString()).hasSize(2);
        List<String> references = List.of(variants.get(0).path("$ref").asText(),
                variants.get(1).path("$ref").asText());
        assertThat(references).containsExactlyInAnyOrder("#/components/schemas/MiniProfileFound",
                "#/components/schemas/MiniProfileNotFound");
        references.forEach(reference -> assertThat(spec.at(reference.replace("#", "")).isMissingNode()).isFalse());
        JsonNode schemas = spec.path("components").path("schemas");
        assertThat(schemas.has("Found")).isFalse();
        assertThat(schemas.has("NotFound")).isFalse();
    }

    @Test
    void publicStaffInvitationDocsStayOnPublicPrefix() throws Exception {
        JsonNode spec = JSON.readTree(get(SPEC).body());
        JsonNode peek = spec.path("paths").path("/api/users/public/staff-invitations/peek").path("post");
        assertThat(peek.path("responses").has("404")).isTrue();
        assertThat(peek.path("requestBody").path("content").path("application/json")
                .path("schema").path("$ref").asText()).contains("StaffInvitationResendOtpRequest");
        JsonNode registration = spec.path("paths").path("/api/users/public/staff-invitations/register").path("post");
        assertThat(registration.path("requestBody").path("content").path("application/json")
                .path("schema").path("$ref").asText()).contains("StaffInvitationRegisterRequest");
    }

    @Test
    void audit_documents_the_snake_case_entity_filter_and_legacy_alias() throws Exception {
        JsonNode parameters = JSON.readTree(get(SPEC).body())
                .path("paths").path("/api/users/admin/audit").path("get").path("parameters");

        assertThat(parameters.toString()).contains("\"name\":\"entity_id\"")
                .contains("\"name\":\"entityId\"")
                .contains("entity_id takes precedence");
    }

    @Test
    void audit_documents_the_sort_parameter_with_its_fields() throws Exception {
        JsonNode parameters = JSON.readTree(get(SPEC).body())
                .path("paths").path("/api/users/admin/audit").path("get").path("parameters");

        JsonNode sort = null;
        int declared = 0;
        for (JsonNode parameter : parameters) {
            if ("sort".equals(parameter.path("name").asText())) {
                sort = parameter;
                declared++;
            }
        }
        // Once: the paging resolver also knows a `sort`, and it must not shadow this one.
        assertThat(declared).isEqualTo(1);
        assertThat(sort.path("schema").path("type").asText()).isEqualTo("string");
        assertThat(sort.path("description").asText())
                .contains("changed_at", "actor", "action", "entity", "subject", "asc|desc");
    }

    @Test
    void el_spec_no_se_sirve_fuera_del_prefijo_publico() throws Exception {
        // La razon de todo el diseño: el gateway solo deja pasar sin JWT lo que
        // matchea /api/*/public/**, y nginx solo proxea /api/. Si el spec deja
        // de colgar de ahi, deja de verse desde el navegador — y el sintoma es
        // un 401 o el index.html del front, nunca "moviste el path".
        //
        // No se fija el codigo exacto: el path default cae en `anyRequest()
        // .authenticated()`, asi que hoy da 401 y no 404. Lo que importa es que
        // NO sirva el spec.
        assertThat(SPEC).startsWith("/api/users/public/");
        assertThat(get("/v3/api-docs").statusCode())
                .as("el path default de springdoc no tiene que servir el spec")
                .isNotEqualTo(200);
    }

    @Test
    void el_spec_declara_el_esquema_de_cookie() throws Exception {
        // No es Bearer por header: el gateway (decision 3, spec "Sesion en
        // Cookies") rechaza un token de persona que llegue por Authorization.
        JsonNode esquema = JSON.readTree(get(SPEC).body())
                .at("/components/securitySchemes/cookieAuth");

        assertThat(esquema.isMissingNode()).isFalse();
        assertThat(esquema.get("type").asText()).isEqualTo("apiKey");
        assertThat(esquema.get("in").asText()).isEqualTo("cookie");
        assertThat(esquema.get("name").asText()).isEqualTo("fu_at");
    }


    @Test
    void la_pantalla_de_swagger_ui_redirige_al_index() throws Exception {
        // OJO con el path de los assets: NO cuelga de swagger-ui.path sino de
        // su PADRE. Con path=/api/users/public/docs, el uiRootPath que arma
        // springdoc es /api/users/public y el index queda en
        // /api/users/public/swagger-ui/index.html, no en /docs/swagger-ui/...
        //
        // Que caiga igual dentro del prefijo publico es lo que hace que esto
        // funcione detras de nginx y del gateway. Un swagger-ui.path con un
        // segmento menos (ej: /api/docs) manda los assets a /api/swagger-ui/**,
        // fuera de /api/*/public/** -> 401 del gateway, pantalla en blanco.
        HttpResponse<String> redir = get(UI);

        assertThat(redir.statusCode()).isEqualTo(302);
        assertThat(redir.headers().firstValue("location")).contains(UI_INDEX);
        assertThat(UI_INDEX).startsWith("/api/users/public/");
    }

    @Test
    void los_recursos_estaticos_de_swagger_ui_se_sirven() throws Exception {
        // EL test del riesgo de add-mappings: esto es un recurso ESTATICO del
        // webjar, no un @RestController. Si springdoc se rinde, aca sale 404.
        // Se piden los dos: el index y el bundle, porque el index lo puede
        // servir el IndexPageTransformer y el bundle no — si solo se probara el
        // index, una pantalla en blanco pasaria el test.
        assertThat(get(UI_INDEX).statusCode()).isEqualTo(200);
        assertThat(get(UI_INDEX).body()).contains("swagger-ui");

        HttpResponse<String> bundle = get("/api/users/public/swagger-ui/swagger-ui-bundle.js");
        assertThat(bundle.statusCode()).isEqualTo(200);
    }

    @Test
    void el_401_y_el_403_se_documentan_solo_en_lo_privado() throws Exception {
        JsonNode paths = JSON.readTree(get(SPEC).body()).get("paths");

        // Publica: el customizer NO le agrega 401/403. Documentar un 401 en una
        // ruta anonima sugiere que puede mandar al login a alguien que no
        // tiene sesion, que es justo lo que el no-negociable 3 evita.
        JsonNode publica = paths.at("/~1api~1users~1public~1registration~1resend-activation/post/responses");
        assertThat(publica.has("401")).isFalse();
        assertThat(publica.has("403")).isFalse();

        // Privada: los dos, puestos por el customizer y no a mano.
        JsonNode privada = paths.at("/~1api~1users~1me/get/responses");
        assertThat(privada.has("401")).isTrue();
        assertThat(privada.has("403")).isTrue();

        JsonNode assessment = paths.at("/~1api~1users~1auth~1assessment-tokens/post/responses");
        assertThat(assessment.has("400")).isTrue();
        assertThat(assessment.has("403")).isTrue();
        assertThat(assessment.get("400").get("description").asText()).contains("validation");
        assertThat(assessment.get("403").get("description").asText()).contains("access-denied");
        assertThat(assessment.get("400").path("content").has("application/problem+json")).isTrue();
        assertThat(assessment.get("403").path("content").has("application/problem+json")).isTrue();

        JsonNode revoke = paths.at("/~1api~1users~1auth~1assessment-tokens~1{attempt_id}/delete/responses");
        assertThat(revoke.has("204")).isTrue();
        assertThat(revoke.has("400")).isTrue();
        assertThat(revoke.has("403")).isTrue();
        assertThat(revoke.has("503")).isTrue();
        assertThat(revoke.get("400").get("description").asText()).contains("validation");
        assertThat(revoke.get("503").get("description").asText()).contains("storage-unavailable");
    }

    @Test
    void el_customizer_no_pisa_el_400_propio_de_un_endpoint() throws Exception {
        // /activate tiene un 400 que NO es `validation`: es `invalid-link`. El
        // customizer corre DESPUES de que springdoc leyo las anotaciones, asi
        // que un addApiResponse a secas lo reemplazaria y la doc diria
        // "validacion fallida" donde el 400 significa "el enlace vencio".
        JsonNode paths = JSON.readTree(get(SPEC).body()).get("paths");
        String propio = paths.at(
                "/~1api~1users~1public~1registration~1activate/post/responses/400/description").asText();
        assertThat(propio).contains("invalid-link");

        // Y donde el endpoint NO dice nada, el customizer sigue rellenando.
        String generico = paths.at("/~1api~1users~1me/get/responses/400/description").asText();
        assertThat(generico).contains("validation");
    }

    @Test
    void assessment_token_documents_snake_case_fields_and_authority() throws Exception {
        JsonNode spec = JSON.readTree(get(SPEC).body());
        JsonNode operation = spec.path("paths").path("/api/users/auth/assessment-tokens").path("post");
        JsonNode requestSchema = operation.path("requestBody").path("content")
                .path("application/json").path("schema");
        JsonNode request = spec.at(requestSchema.path("$ref").asText().replace("#", ""));
        JsonNode responseSchema = operation.path("responses").path("200").path("content")
                .path("*/*").path("schema");
        JsonNode response = spec.at(responseSchema.path("$ref").asText().replace("#", ""));

        JsonNode requestProperties = request.path("properties");
        assertThat(requestProperties.has("student_id")).isTrue();
        assertThat(requestProperties.has("attempt_id")).isTrue();
        assertThat(requestProperties.has("expires_at")).isTrue();
        assertThat(requestProperties.has("audience")).isTrue();
        assertThat(requestProperties.has("scopes")).isTrue();
        assertThat(requestProperties.has("studentId")).isFalse();
        JsonNode responseProperties = response.path("properties");
        assertThat(responseProperties.has("access_token")).isTrue();
        assertThat(responseProperties.has("token_type")).isTrue();
        assertThat(responseProperties.has("expires_at")).isTrue();
        assertThat(responseProperties.has("jti")).isTrue();
        assertThat(responseProperties.has("accessToken")).isFalse();
        assertThat(operation.path("description").asText()).contains("users.assessment.issue");
    }

    @Test
    void client_credentials_documents_assessment_scope_rejection() throws Exception {
        JsonNode response = JSON.readTree(get(SPEC).body()).at(
                "/paths/~1api~1users~1public~1auth~1token/post/responses/400");
        String description = response.path("description").asText();
        assertThat(description).contains("Assessment scopes");
        assertThat(response.path("content").has("application/problem+json")).isTrue();
    }

    @Test
    void git_author_route_documents_its_scope_and_response_fields() throws Exception {
        JsonNode paths = JSON.readTree(get(SPEC).body()).get("paths");
        JsonNode operation = paths.at("/~1api~1users~1profile~1{id}~1git-author/get");
        JsonNode schema = JSON.readTree(get(SPEC).body())
                .at("/components/schemas/GitAuthorResponse/properties");

        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.toString()).contains("users.git-author.read", "GitAuthorResponse");
        assertThat(schema.has("user_id")).isTrue();
        assertThat(schema.has("github_username")).isTrue();
        assertThat(schema.has("author_email")).isTrue();
    }

    @Test
    void admin_contacts_documents_names_only_rows() throws Exception {
        JsonNode properties = JSON.readTree(get(SPEC).body())
                .at("/components/schemas/AdminContactResponse/properties");

        List<String> names = new java.util.ArrayList<>();
        properties.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder("id", "first_names", "last_names");
    }

    @Test
    void el_swagger_config_apunta_al_spec_propio() throws Exception {
        // Es el JSON que la pantalla pide para saber que spec cargar. Si esto
        // no resuelve, la UI abre vacia aunque el spec exista.
        HttpResponse<String> cfg = get(SPEC + "/swagger-config");

        assertThat(cfg.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(cfg.body()).toString()).contains(SPEC);
    }
}
