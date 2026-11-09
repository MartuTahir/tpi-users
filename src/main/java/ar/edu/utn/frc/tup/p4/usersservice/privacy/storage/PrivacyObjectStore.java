package ar.edu.utn.frc.tup.p4.usersservice.privacy.storage;

import java.util.List;
import java.util.Optional;

/**
 * The object storage of the privacy module: the export bucket and the
 * erasure-ledger bucket. A port so the module never touches the S3 client
 * directly and the tests can use memory.
 */
public interface PrivacyObjectStore {

    /**
     * @param bucket      bucket name
     * @param key         object key
     * @param content     bytes to store
     * @param contentType media type
     */
    void put(String bucket, String key, byte[] content, String contentType);

    /**
     * @param bucket bucket name
     * @param key    object key
     * @return the bytes, or empty when the object does not exist
     */
    Optional<byte[]> get(String bucket, String key);

    /**
     * Deletes an object; a missing object is not an error.
     *
     * @param bucket bucket name
     * @param key    object key
     */
    void delete(String bucket, String key);

    /**
     * @param bucket bucket name
     * @param prefix key prefix
     * @return the keys under the prefix, in key order
     */
    List<String> list(String bucket, String prefix);
}
