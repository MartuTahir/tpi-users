package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies that supported asset types are identified from their bytes. */
class AssetSnifferTest {

    @TempDir
    Path tempDir;

    @Test
    void recognizesSupportedImageSignatures() throws Exception {
        assertThat(sniff(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff}))
                .isEqualTo(AssetSniffer.JPEG);
        assertThat(sniff(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a}))
                .isEqualTo(AssetSniffer.PNG);
        assertThat(sniff(new byte[] {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'}))
                .isEqualTo(AssetSniffer.WEBP);
    }

    @Test
    void rejectsUnknownAndMalformedGlbBytes() throws Exception {
        assertThat(sniff("not an asset".getBytes())).isNull();
        assertThat(sniff(new byte[] {'g', 'l', 'T', 'F', 2, 0, 0, 0})).isNull();
    }

    private String sniff(byte[] bytes) throws Exception {
        Path file = Files.createTempFile(tempDir, "asset-", ".bin");
        Files.write(file, bytes);
        return AssetSniffer.sniff(file);
    }
}
