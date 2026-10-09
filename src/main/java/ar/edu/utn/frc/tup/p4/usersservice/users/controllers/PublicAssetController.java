package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetObject;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;

/** Anonymous immutable read of an asset by its content hash. */
@Tag(name = "Assets", description = "Asset endpoints exist only when `users.assets.enabled=true`.")
@RestController
@ConditionalOnProperty(name = "users.assets.enabled", havingValue = "true")
@RequestMapping("${app.api.public-path}/assets")
public class PublicAssetController {

    /** Schema type for textual OpenAPI fields. */
    private static final String STRING_SCHEMA = "string";
    /** Header preventing media-type sniffing on public assets. */
    private static final String NOSNIFF_HEADER = "X-Content-Type-Options";

    /** Logger for aborted streams; it never receives a storage key. */
    private static final Logger LOG = LoggerFactory.getLogger(PublicAssetController.class);
    /** Immutable cache policy for content-addressed URLs. */
    private static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

    /** Application service for asset reads. */
    private final AssetService assets;

    /** @param assetService application service for asset reads */
    public PublicAssetController(AssetService assetService) {
        this.assets = assetService;
    }

    /**
     * Streams an asset after its existence has been checked when conditional.
     *
     * @param hash lower-case SHA-256 hash
     * @param ifNoneMatch optional ETag condition
     * @return asset bytes or 304
     */
    @Operation(summary = "Reads an asset by hash",
            description = "Anonymous read. Content-addressed assets use immutable one-year caching. "
                    + "This endpoint exists only when `users.assets.enabled=true`.")
    @ApiResponse(responseCode = "200", description = "The asset bytes with their stored content type.",
            content = @Content(mediaType = "*/*",
                    schema = @Schema(type = STRING_SCHEMA, format = "binary")),
            headers = {
                    @Header(name = "Content-Type", schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = "Content-Length", schema = @Schema(type = "integer", format = "int64")),
                    @Header(name = HttpHeaders.ETAG, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = HttpHeaders.CACHE_CONTROL, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = NOSNIFF_HEADER, schema = @Schema(type = STRING_SCHEMA))
            })
    @ApiResponse(responseCode = "304", description = "The caller already has this asset; ETag and "
            + "Cache-Control are returned without a body.",
            headers = {
                    @Header(name = HttpHeaders.ETAG, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = HttpHeaders.CACHE_CONTROL, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = NOSNIFF_HEADER, schema = @Schema(type = STRING_SCHEMA))
            }, content = @Content, useReturnTypeSchema = false)
    @ApiResponse(responseCode = "404", description = "`type`: `asset-not-found`. The hash format is "
            + "invalid or no asset exists for the hash.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`. Storage is "
            + "unconfigured or unavailable.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{hash}")
    public ResponseEntity<StreamingResponseBody> get(
            @PathVariable String hash,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        if (ifNoneMatch != null) {
            AssetObject meta = assets.stat(hash);
            if (matches(ifNoneMatch, hash)) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers(meta, false)).build();
            }
        }
        AssetObject object = assets.open(hash);
        String requestId = MDC.get("requestId");
        String traceId = MDC.get("traceId");
        StreamingResponseBody body = output -> {
            try (InputStream input = object.body()) {
                input.transferTo(output);
            } catch (IOException exception) {
                LOG.warn("Asset stream aborted requestId={} traceId={}", requestId, traceId);
                throw exception;
            }
        };
        return ResponseEntity.ok().headers(headers(object, true)).body(body);
    }

    /**
     * Returns asset metadata without opening a byte stream.
     *
     * @param hash lower-case SHA-256 hash
     * @param ifNoneMatch optional ETag condition
     * @return headers or 304
     */
    @Operation(summary = "Reads an asset's headers by hash",
            description = "Anonymous metadata read with immutable one-year caching; the response has no body. "
                    + "This endpoint exists only when `users.assets.enabled=true`.")
    @ApiResponse(responseCode = "200", description = "The asset metadata.",
            headers = {
                    @Header(name = "Content-Type", schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = "Content-Length", schema = @Schema(type = "integer", format = "int64")),
                    @Header(name = HttpHeaders.ETAG, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = HttpHeaders.CACHE_CONTROL, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = NOSNIFF_HEADER, schema = @Schema(type = STRING_SCHEMA))
            })
    @ApiResponse(responseCode = "304", description = "The caller already has this asset; ETag and "
            + "Cache-Control are returned without a body.",
            headers = {
                    @Header(name = HttpHeaders.ETAG, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = HttpHeaders.CACHE_CONTROL, schema = @Schema(type = STRING_SCHEMA)),
                    @Header(name = NOSNIFF_HEADER, schema = @Schema(type = STRING_SCHEMA))
            })
    @ApiResponse(responseCode = "404", description = "`type`: `asset-not-found`. The hash format is "
            + "invalid or no asset exists for the hash.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`. Storage is "
            + "unconfigured or unavailable.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @RequestMapping(value = "/{hash}", method = RequestMethod.HEAD)
    public ResponseEntity<Void> head(
            @PathVariable String hash,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        AssetObject meta = assets.stat(hash);
        if (ifNoneMatch != null && matches(ifNoneMatch, hash)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers(meta, false)).build();
        }
        return ResponseEntity.ok().headers(headers(meta, true)).build();
    }

    private static HttpHeaders headers(AssetObject object, boolean entityHeaders) {
        HttpHeaders headers = new HttpHeaders();
        headers.setETag("\"" + object.hash() + "\"");
        headers.set(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL);
        headers.add(NOSNIFF_HEADER, "nosniff");
        if (entityHeaders) {
            headers.setContentType(MediaType.parseMediaType(object.contentType()));
            headers.setContentLength(object.size());
        }
        return headers;
    }

    private static boolean matches(String header, String hash) {
        String expected = "\"" + hash + "\"";
        for (String candidate : header.split(",")) {
            String trimmed = candidate.trim();
            if ("*".equals(trimmed)
                    || expected.equals(trimmed.startsWith("W/") ? trimmed.substring(2) : trimmed)) {
                return true;
            }
        }
        return false;
    }
}
