package ar.edu.utn.frc.tup.p4.privacy.util;

import java.util.UUID;

/**
 * Dissociation (category B): the person id is replaced by a random one and no
 * equivalence table or key is kept, so the link cannot be rebuilt.
 */
public final class Dissociator {

    private Dissociator() {
    }

    /** @return a fresh random identifier unrelated to any person */
    public static String newPseudonym() {
        return UUID.randomUUID().toString();
    }
}
