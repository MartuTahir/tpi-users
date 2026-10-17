package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import java.util.Arrays;
import java.util.List;

/**
 * Stores a profile's social links as one column: one absolute URL per line.
 * An empty list is stored as SQL {@code NULL}.
 */
final class SocialLinkListConverter {

    private SocialLinkListConverter() {
        // Static helper.
    }

    /**
     * @param links the links to store
     * @return one URL per line, or {@code null} when there are none
     */
    static String toColumn(List<String> links) {
        if (links == null || links.isEmpty()) {
            return null;
        }
        return String.join("\n", links);
    }

    /**
     * @param stored the stored lines, or {@code null}
     * @return the links, never {@code null}
     */
    static List<String> fromColumn(String stored) {
        if (stored == null || stored.isBlank()) {
            return List.of();
        }
        return List.copyOf(Arrays.asList(stored.split("\n", -1)));
    }
}
