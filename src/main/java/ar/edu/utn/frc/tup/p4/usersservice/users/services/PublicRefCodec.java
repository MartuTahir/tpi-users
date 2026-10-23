package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PublicRefProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Turns the id of an account into an opaque reference for public URLs, and back. A UUID is exactly
 * one AES block, so the reference is that block enciphered with a secret key: the same account
 * always gets the same reference, nothing is stored, and without the key it cannot be reversed.
 * The id is not a secret by itself, but a URL that carries it hands out the internal identifier.
 * Both forms are accepted where a reference is read, because other services call with the UUID.
 */
// Javadoc kept whole: the reasoning does not fit six short lines.
@SuppressWarnings("PMD.CommentSize")
@Component
public final class PublicRefCodec {

    /** Bytes of an AES-128 key and of a UUID, which is exactly one block. */
    private static final int BLOCK_BYTES = 16;

    /** Length of the reference: 16 bytes in base64 without padding. */
    private static final int REF_LENGTH = 22;

    /** Label that separates this key from the TOTP master key it can be derived from. */
    private static final String CONTEXT = "public-ref-v1";

    /** Alphabet of a reference (base64 url-safe, no padding). */
    private static final Pattern REF = Pattern.compile("[A-Za-z0-9_-]{" + REF_LENGTH + "}");

    /** Canonical text of a UUID. */
    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** Key that enciphers the identifiers. */
    private final SecretKeySpec key;

    /**
     * Reads the key, or derives it from the TOTP master key when none is set. Building it checks
     * the key, so a malformed one stops the application at start. No message names the value.
     *
     * @param properties settings of the reference
     * @param totp TOTP settings, whose master key is the fallback source
     */
    public PublicRefCodec(PublicRefProperties properties, TotpProperties totp) {
        this.key = new SecretKeySpec(keyBytes(properties.key(), totp.encryptionKey()), "AES");
    }

    /**
     * Returns the opaque reference of an account.
     *
     * @param id account identifier
     * @return 22 url-safe characters, always the same for the same account
     */
    public String encode(UUID id) {
        byte[] block = ByteBuffer.allocate(BLOCK_BYTES)
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(apply(Cipher.ENCRYPT_MODE, block));
    }

    /**
     * Reads a reference.
     *
     * @param ref the text of a reference
     * @return the account it stands for, empty when it is not a reference
     */
    public Optional<UUID> decode(String ref) {
        if (ref == null || !REF.matcher(ref).matches()) {
            return Optional.empty();
        }
        byte[] block = apply(Cipher.DECRYPT_MODE, Base64.getUrlDecoder().decode(ref));
        ByteBuffer buffer = ByteBuffer.wrap(block);
        return Optional.of(new UUID(buffer.getLong(), buffer.getLong()));
    }

    /**
     * Reads the identifier of a path, which is either a UUID or a reference. Anything else answers
     * the same 404 as an account that does not exist, so the answer never tells which one it was.
     *
     * @param value text of the path variable
     * @return the account identifier
     */
    public UUID resolve(String value) {
        if (value != null && UUID_TEXT.matcher(value).matches()) {
            return UUID.fromString(value);
        }
        return decode(value).orElseThrow(ApiException::routeNotFound);
    }

    private byte[] apply(int mode, byte[] block) {
        try {
            // One block, no padding: the same input must give the same reference.
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(mode, key);
            return cipher.doFinal(block);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES is not available", e);
        }
    }

    // The decoder's own message quotes the offending character of the key, so the cause is dropped.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private static byte[] keyBytes(String own, String totpMaster) {
        if (own != null && !own.isBlank()) {
            byte[] raw;
            try {
                raw = Base64.getDecoder().decode(own.trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("users.public-ref.key is not valid base64");
            }
            if (raw.length != BLOCK_BYTES) {
                Arrays.fill(raw, (byte) 0);
                throw new IllegalStateException(
                        "users.public-ref.key must be exactly " + BLOCK_BYTES + " bytes once decoded");
            }
            return raw;
        }
        if (totpMaster == null || totpMaster.isBlank()) {
            throw new IllegalStateException(
                    "users.public-ref.key is required when users.totp.encryption-key is not set");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(totpMaster.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Arrays.copyOf(mac.doFinal(CONTEXT.getBytes(StandardCharsets.UTF_8)), BLOCK_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
