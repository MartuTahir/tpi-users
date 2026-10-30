package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;

import java.util.UUID;

/**
 * Immutable authority of the password proof.
 * @param userId proof owner
 * @param namespace platform or organization scope
 * @param epoch authority at password verification
 */
record ChallengeAuthority(UUID userId, String namespace, long epoch) {
    /** Number of versioned binding fields. */
    private static final int FIELD_COUNT = 4;
    /** Position of the captured authority. */
    private static final int EPOCH_FIELD = 3;
    static String key(String challengeId, UUID organizationId) {
        return "desafio-autoridad:v1:" + namespaceOf(organizationId) + ":" + challengeId;
    }

    static String namespaceOf(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    String encode() {
        return "1|" + userId + "|" + namespace + "|" + epoch;
    }

    static ChallengeAuthority decode(String value, String owner, UUID organizationId) {
        try {
            String[] fields = value.split("\\|", -1);
            if (fields.length != FIELD_COUNT || !"1".equals(fields[0]) || !owner.equals(fields[1])
                    || !namespaceOf(organizationId).equals(fields[2])) {
                throw ApiException.invalidCode();
            }
            long epoch = Long.parseLong(fields[EPOCH_FIELD]);
            if (epoch < 0) {
                throw ApiException.invalidCode();
            }
            return new ChallengeAuthority(UUID.fromString(owner), fields[2], epoch);
        } catch (IllegalArgumentException ex) {
            throw (ApiException) ApiException.invalidCode().initCause(ex);
        }
    }
}
