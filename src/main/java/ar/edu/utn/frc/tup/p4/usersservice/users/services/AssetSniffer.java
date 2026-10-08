package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** Decides an asset's content type from its bytes. */
final class AssetSniffer {

    /** JPEG. */
    static final String JPEG = "image/jpeg";
    /** PNG. */
    static final String PNG = "image/png";
    /** WebP. */
    static final String WEBP = "image/webp";
    /** Binary glTF. */
    static final String GLB = "model/gltf-binary";
    /** Every type this class can recognize. */
    static final Set<String> SUPPORTED = Set.of(JPEG, PNG, WEBP, GLB);

    /** Bytes read from the start of the file. */
    private static final int HEAD_BYTES = 32;
    /** JPEG signature. */
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    /** PNG signature. */
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    /** RIFF container signature. */
    private static final byte[] RIFF_MAGIC = {'R', 'I', 'F', 'F'};
    /** WebP form type. */
    private static final byte[] WEBP_MAGIC = {'W', 'E', 'B', 'P'};
    /** GLB signature. */
    private static final byte[] GLB_MAGIC = {'g', 'l', 'T', 'F'};
    /** Offset of the WebP form type. */
    private static final int WEBP_FORM_OFFSET = 8;
    /** GLB header plus the first chunk header. */
    private static final int GLB_HEADER = 20;
    /** Offset of the GLB version. */
    private static final int GLB_VERSION_OFFSET = 4;
    /** Offset of the GLB total length. */
    private static final int GLB_LENGTH_OFFSET = 8;
    /** Offset of the first chunk length. */
    private static final int GLB_CHUNK_LENGTH_OFFSET = 12;
    /** Offset of the first chunk type. */
    private static final int GLB_CHUNK_TYPE_OFFSET = 16;
    /** Little-endian JSON chunk type. */
    private static final int GLB_JSON_CHUNK = 0x4E4F534A;
    /** The only supported GLB version. */
    private static final long GLB_VERSION = 2;
    /** Mask for unsigned 32-bit values. */
    private static final long UINT_MASK = 0xFFFFFFFFL;

    private AssetSniffer() { }

    /**
     * @param file the captured bytes
     * @return the recognized content type, or {@code null}
     * @throws IOException when the file cannot be read
     */
    static String sniff(Path file) throws IOException {
        long size = Files.size(file);
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(HEAD_BYTES);
        }
        return sniff(head, size);
    }

    /**
     * @param head the first bytes of the content; 12 are enough for the image types
     * @param size the full content size, which a GLB must match
     * @return the recognized content type, or {@code null}
     */
    static String sniff(byte[] head, long size) {
        if (startsWith(head, JPEG_MAGIC)) {
            return JPEG;
        }
        if (startsWith(head, PNG_MAGIC)) {
            return PNG;
        }
        if (startsWith(head, RIFF_MAGIC) && regionEquals(head, WEBP_FORM_OFFSET, WEBP_MAGIC)) {
            return WEBP;
        }
        return isGlb(head, size) ? GLB : null;
    }

    private static boolean isGlb(byte[] head, long size) {
        if (head.length < GLB_HEADER || !startsWith(head, GLB_MAGIC)) {
            return false;
        }
        ByteBuffer buffer = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        long version = buffer.getInt(GLB_VERSION_OFFSET) & UINT_MASK;
        long length = buffer.getInt(GLB_LENGTH_OFFSET) & UINT_MASK;
        long chunkLength = buffer.getInt(GLB_CHUNK_LENGTH_OFFSET) & UINT_MASK;
        int chunkType = buffer.getInt(GLB_CHUNK_TYPE_OFFSET);
        return version == GLB_VERSION && length == size && chunkType == GLB_JSON_CHUNK
                && chunkLength > 0 && GLB_HEADER + chunkLength <= size;
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return regionEquals(bytes, 0, prefix);
    }

    private static boolean regionEquals(byte[] bytes, int offset, byte[] expected) {
        if (bytes.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (bytes[offset + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
