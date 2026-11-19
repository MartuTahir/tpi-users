package ar.edu.utn.frc.tup.p4.usersservice.config;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;

/**
 * The service's OpenAPI specification.
 *
 * <p>Auth is documented as a cookie, not Bearer and not the X-* headers. This
 * service does NOT validate JWTs (DEC-08): it trusts {@code X-User-Id} /
 * {@code X-User-Roles} injected by the gateway. Readers open this page through
 * nginx:3000, so "Try it out" goes nginx -&gt; gateway -&gt; here and the
 * gateway adds the X-* headers; documenting them as client-supplied would
 * document the vulnerability of non-negotiable 1 and invite exactly what it
 * prohibits. Not Bearer either: the gateway requires a person principal in
 * the {@code fu_at} cookie and rejects the same token in {@code Authorization}
 * with 401, so a Bearer example would produce a misleading 401. No
 * {@code servers} entry: same origin as the API, so relative paths work, and
 * an absolute URL would break when the compose port or host changes.
 */
@Configuration
// Javadoc kept whole: it carries either one @param per dependency or the
// decision behind the endpoint, and six lines do not fit it.
@SuppressWarnings("PMD.CommentSize")
public class OpenApiConfig {

    /** The name private controllers use to reference the scheme. */
    public static final String COOKIE_SCHEME = "cookieAuth";

    /** The name service-facing controllers use to reference the scheme. */
    public static final String SERVICE_SCHEME = "serviceToken";

    /** The name of the reusable error-body schema. */
    private static final String PROBLEM = "ProblemDetail";

    /** Example status used in the {@code invalid-credentials} problem body. */
    private static final int EXAMPLE_INVALID_CREDENTIALS_STATUS = 401;

    /**
     * Builds the OpenAPI document for the service.
     *
     * <p>Safe to extend: callers overriding this should keep the cookie scheme
     * declared (it is the gateway-validated mechanism) and should not introduce
     * a {@code servers} entry (it would break "Try it out" on relative paths).
     *
     * @return the {@link OpenAPI} bean consumed by springdoc.
     */
    @Bean
    OpenAPI usersServiceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("users-service - Topic 01 - Identity and Users")
                        .version("v1")
                        .description("""
                                Owner of platform identity: registration, credentials, sessions,
                                roles and token issuance.

                                **Everything enters through the API gateway.** This service does
                                not publish ports and does not validate the JWT: it trusts the
                                `X-*` headers injected by the gateway after validating the
                                signature and session.

                                **Errors are always `application/problem+json`** and carry a
                                stable `code`, plus `params`, `errors` and `timestamp`. Text
                                is picked by `code`, never by status. The `type` field is kept
                                for compatibility; its values live under
                                `https://tpi.utn.frc/errors/`.

                                Routes under `/api/users/public/**` are anonymous; all others
                                require a current access token."""))
                .components(new Components().addSecuritySchemes(SERVICE_SCHEME, serviceScheme())
                        .addSecuritySchemes(COOKIE_SCHEME,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE)
                                .name(SessionCookieService.ACCESS_COOKIE)
                                .description("""
                                        The HttpOnly cookie set by `POST /api/users/public/auth/2fa/verify`
                                        (or `/refresh`). The GATEWAY validates it, not this service.

                                        It does NOT use the `Authorization` header: the gateway rejects
                                        a person token arriving there with 401 (decision 3, "Cookie
                                        Sessions" spec). Since this page is served from the same origin
                                        as the API, the browser sends the cookie automatically after you
                                        log in here; there is nothing to paste into "Authorize".

                                        Be aware of two known pitfalls when testing here: wait about
                                        4 seconds after login (the gateway caches session state for
                                        3 seconds), and the stack's first login may return 503 because
                                        BCrypt cost 12 is slow on a cold JVM.""")));
    }

    private static SecurityScheme serviceScheme() {
        return new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .description("A gateway-validated service token with scope `users.assets.write` and "
                        + "audience `users-service`.");
    }

    /**
     * Error responses shared by every endpoint, added in one place.
     *
     * <p>Non-negotiable 2: same media type, same body, clients branch on
     * {@code type}. Repeating four {@code @ApiResponse} annotations on ~28 methods
     * copies a single decision 112 times. 401/403 are added ONLY to private
     * routes: a public route cannot return 401 (non-negotiable 3).
     *
     * @param publicPath the {@code app.api.public-path} prefix; routes under it
     *                   stay anonymous in the spec.
     * @return a customizer that mutates the spec with the shared error bodies.
     */
    @Bean
    OpenApiCustomizer errorResponses(@Value("${app.api.public-path}") String publicPath) {
        return openApi -> {
            openApi.getComponents().addSchemas(PROBLEM, problemDetailSchema());

            openApi.getPaths().forEach((path, item) -> item.readOperations().forEach(op -> {
                // Even a GET without a body can return 400: an {id} that cannot
                // be converted to UUID goes through the same @RestControllerAdvice.
                // Asset hashes are strings and invalid formats deliberately map
                // to asset-not-found, so this path must not get the generic 400.
                if (!path.equals(publicPath + "/assets/{hash}")) {
                    addIfMissing(op, "400", "Validation failed. `type`: `validation`.");
                }

                if (isPrivate(path, publicPath)) {
                    addIfMissing(op, "401", "No valid identity. `type`: `not-authenticated`.");
                    addIfMissing(op, "403",
                            "Insufficient role, or an account blocked by a gate. `type`: "
                            + "`access-denied`, `pending-account`, `account-suspended`, `password-change-required` "
                            + "or `onboarding-pending`.");
                }
            }));
        };
    }

    /**
     * JWKS does not use the public prefix - it is a web convention (RFC 8615),
     * not a project convention - but it is still anonymous: SecurityConfig
     * allows it with permitAll. Without this exception it would be documented
     * as if it could return 401.
     *
     * @param path       the OpenAPI path being inspected.
     * @param publicPath the {@code app.api.public-path} prefix.
     * @return {@code true} when the path requires authentication in the spec.
     */
    private boolean isPrivate(String path, String publicPath) {
        return !path.startsWith(publicPath) && !path.startsWith("/.well-known");
    }

    /**
     * Adds the status code only if the endpoint has not documented it already.
     *
     * <p>This is correctness, not optimization. Several endpoints have a 400 that
     * is NOT {@code validation} ({@code invalid-code} and {@code invalid-link});
     * an unconditional {@code addApiResponse} would overwrite them because the
     * customizer runs AFTER springdoc reads the annotations.
     *
     * @param op          the operation being customized.
     * @param code        the HTTP status code as a string (e.g. {@code "400"}).
     * @param description the human-readable description for the spec.
     */
    private void addIfMissing(io.swagger.v3.oas.models.Operation op, String code, String description) {
        if (op.getResponses().get(code) == null) {
            op.getResponses().addApiResponse(code, problemResponse(description));
        }
    }

    private ApiResponse problemResponse(String description) {
        return new ApiResponse()
                .description(description)
                .content(new Content().addMediaType("application/problem+json",
                        new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM))));
    }

    private Schema<?> problemDetailSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.description("""
                RFC 9457. Clients pick their text by `code`, a stable identifier
                that is never renamed or reused. `type` keeps identifying the
                error for the clients that still read it. All `type` values live
                under `https://tpi.utn.frc/errors/`.""");
        schema.addProperty("type", new StringSchema()
                .description("The error identity the front still branches on. Kept for compatibility.")
                .example("https://tpi.utn.frc/errors/invalid-credentials"));
        schema.addProperty("title", new StringSchema().example("Invalid credentials"));
        schema.addProperty("status", new Schema<Integer>().type("integer").format("int32")
                .example(EXAMPLE_INVALID_CREDENTIALS_STATUS));
        schema.addProperty("detail", new StringSchema()
                .description("Text for people and logs. Not a stable identifier: translate by `code`.")
                .example("The e-mail address or password does not match."));
        schema.addProperty("instance", new StringSchema()
                .description("The path of the failed request.")
                .example("/api/users/public/auth/login"));
        schema.addProperty("request_id", new StringSchema()
                .description("The `X-Request-Id` of the failed request, when it sent a valid one."));
        schema.addProperty("code", codeSchema("Stable identifier of the error. The only field the front uses to pick a text.")
                .example(UsersErrorCode.USERS_INVALID_CREDENTIALS.name()));
        schema.addProperty("params", new ObjectSchema()
                .additionalProperties(true)
                .description("Named variables of the message, in camelCase. `{}` when there are none."));
        schema.addProperty("errors", new ArraySchema()
                .items(errorItemSchema())
                .description("One item per invalid field. `[]` when it is not a validation error."));
        schema.addProperty("timestamp", new StringSchema().format("date-time")
                .description("ISO-8601 in UTC with its zone.")
                .example("2026-10-12T15:04:05Z"));
        return schema;
    }

    private Schema<?> errorItemSchema() {
        ObjectSchema item = new ObjectSchema();
        StringSchema field = new StringSchema();
        field.setNullable(true);
        field.description("JSON name of the invalid field, `null` when the failure is not about one field.")
                .example("email");
        item.addProperty("field", field);
        item.addProperty("code", codeSchema("Code of the failure of this field."));
        item.addProperty("params", new ObjectSchema().additionalProperties(true)
                .description("Named variables, e.g. `min` and `max`. The value that was sent is never returned."));
        return item;
    }

    private StringSchema codeSchema(String description) {
        StringSchema code = new StringSchema();
        code.setDescription(description);
        code.setEnum(Arrays.stream(UsersErrorCode.values()).map(Enum::name).toList());
        return code;
    }
}
