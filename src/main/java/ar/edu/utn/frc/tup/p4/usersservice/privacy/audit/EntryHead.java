package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * The fixed part of a chain entry; hashes it together with the payload.
 *
 * @param chainKey  chain key
 * @param seq       sequence number
 * @param prev      previous hash
 * @param createdAt fixed-width UTC timestamp
 */
record EntryHead(String chainKey, long seq, String prev, String createdAt) {

    /** Separator between hashed fields; never present in values. */
    private static final char SEP = '\u001f';

    /**
     * @param values payload values in column order (null hashes as empty)
     * @return lowercase hex SHA-256 of the canonical string
     */
    String hash(List<String> values) {
        StringBuilder canonical = new StringBuilder(chainKey).append(SEP).append(seq)
                .append(SEP).append(prev).append(SEP).append(createdAt);
        for (String value : values) {
            canonical.append(SEP).append(value == null ? "" : value);
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
