package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetObject;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Headers, conditional requests and the HEAD/GET split of public reads. */
class PublicAssetControllerTest {

    private static final String HASH = "b".repeat(64);

    private final AssetService assets = mock(AssetService.class);
    private final PublicAssetController controller = new PublicAssetController(assets);

    @Test
    void getStreamsBytesWithImmutableHeaders() throws Exception {
        when(assets.open(HASH)).thenReturn(object(new byte[] {1, 2, 3}));

        ResponseEntity<StreamingResponseBody> response = controller.get(HASH, null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getETag()).isEqualTo('"' + HASH + '"');
        assertThat(response.getHeaders().getCacheControl())
                .isEqualTo("public, max-age=31536000, immutable");
        assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(output.toByteArray()).containsExactly(1, 2, 3);
    }

    @Test
    void matchingEtagChecksExistenceAndNeverOpensAStream() {
        when(assets.stat(HASH)).thenReturn(new AssetObject(HASH, 3, "image/png", null));

        ResponseEntity<StreamingResponseBody> response = controller.get(HASH, '"' + HASH + '"');

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);
        assertThat(response.getBody()).isNull();
        assertThat(response.getHeaders().getETag()).isEqualTo('"' + HASH + '"');
        assertThat(response.getHeaders().getCacheControl())
                .isEqualTo("public, max-age=31536000, immutable");
        verify(assets, never()).open(anyString());
    }

    @Test
    void matchingEtagOnHeadReturnsCacheHeadersWithoutABody() {
        when(assets.stat(HASH)).thenReturn(new AssetObject(HASH, 3, "image/png", null));

        ResponseEntity<Void> response = controller.head(HASH, '"' + HASH + '"');

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);
        assertThat(response.getBody()).isNull();
        assertThat(response.getHeaders().getETag()).isEqualTo('"' + HASH + '"');
        assertThat(response.getHeaders().getCacheControl())
                .isEqualTo("public, max-age=31536000, immutable");
        assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        verify(assets, never()).open(anyString());
    }

    @Test
    void unknownEtagCandidateStillReturnsNotFound() {
        when(assets.stat(HASH)).thenThrow(ApiException.assetNotFound());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.get(HASH, '"' + HASH + '"'))
                .isInstanceOf(ApiException.class);
        verify(assets, never()).open(anyString());
    }

    @Test
    void missingLengthIsMappedToStorageUnavailable() {
        when(assets.open(HASH)).thenThrow(ApiException.storageUnavailable());
        assertThatThrownBy(() -> controller.get(HASH, null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(
                                ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes.STORAGE_UNAVAILABLE));

        when(assets.stat(HASH)).thenThrow(ApiException.storageUnavailable());
        assertThatThrownBy(() -> controller.head(HASH, null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(
                                ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes.STORAGE_UNAVAILABLE));
    }

    @Test
    void headUsesMetadataOnly() {
        when(assets.stat(HASH)).thenReturn(new AssetObject(HASH, 3, "image/png", null));

        ResponseEntity<Void> response = controller.head(HASH, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentLength()).isEqualTo(3);
        verify(assets, never()).open(anyString());
    }

    private static AssetObject object(byte[] bytes) {
        return new AssetObject(HASH, bytes.length, "image/png", new ByteArrayInputStream(bytes));
    }
}
