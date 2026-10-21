package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Why an upload was refused: the {@code params} of the invalid avatar,
 * banner and asset errors. Limits are configuration, never the caller's input.
 */
public final class MediaRejection {

    /** The reason when the declared content type is not allowed. */
    public static final String CONTENT_TYPE_NOT_ALLOWED = "CONTENT_TYPE_NOT_ALLOWED";

    /** The reason when the size is zero or above the ceiling. */
    public static final String SIZE_OUT_OF_RANGE = "SIZE_OUT_OF_RANGE";

    /** The reason when the stored bytes are not what was declared. */
    public static final String CONTENT_MISMATCH = "CONTENT_MISMATCH";

    /** Name of the {@code params} entry holding the rejection reason. */
    private static final String PARAM_REASON = "reason";

    /** Name of the {@code params} entry holding the allowed content types. */
    private static final String PARAM_ALLOWED_TYPES = "allowedTypes";

    /** Name of the {@code params} entry holding the largest size in bytes. */
    private static final String PARAM_MAX = "max";

    /** Named variables of the error. */
    private final Map<String, Object> values = new LinkedHashMap<>();

    private MediaRejection(String reason) {
        values.put(PARAM_REASON, reason);
    }

    /**
     * @param allowedTypes the content types that would have been accepted
     * @return the rejection of a content type that is not allowed
     */
    public static MediaRejection contentTypeNotAllowed(Collection<String> allowedTypes) {
        return new MediaRejection(CONTENT_TYPE_NOT_ALLOWED).allowing(allowedTypes);
    }

    /**
     * @param max the largest size accepted, in bytes
     * @return the rejection of a size outside {@code 1..max}
     */
    public static MediaRejection sizeOutOfRange(long max) {
        MediaRejection rejection = new MediaRejection(SIZE_OUT_OF_RANGE);
        rejection.values.put(PARAM_MAX, max);
        return rejection;
    }

    /**
     * @param allowedTypes the content types that would have been accepted
     * @return the rejection of bytes that are not the declared type
     */
    public static MediaRejection contentMismatch(Collection<String> allowedTypes) {
        return new MediaRejection(CONTENT_MISMATCH).allowing(allowedTypes);
    }

    private MediaRejection allowing(Collection<String> allowedTypes) {
        values.put(PARAM_ALLOWED_TYPES, List.copyOf(new TreeSet<>(allowedTypes)));
        return this;
    }

    /** @return the named variables to put in the error {@code params} */
    Map<String, Object> params() {
        return values;
    }
}
