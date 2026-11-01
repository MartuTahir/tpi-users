package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rules shared by the startup reconciliation and the platform edits of the base packs: the system packs
 * {@link FactoryPack} defines. {@code ADMIN} and {@code ORG_ADMIN} share one permission set, so a change to one
 * applies to both.
 */
@SuppressWarnings("PMD.CommentSize")
public final class BasePacks {

    private BasePacks() { }

    /**
     * Returns the packs a change to one base pack applies to.
     *
     * @param pack the base pack changed
     * @return {@code ADMIN} and {@code ORG_ADMIN} together, any other pack alone
     */
    public static List<FactoryPack> linked(FactoryPack pack) {
        return pack == FactoryPack.ADMIN || pack == FactoryPack.ORG_ADMIN
                ? List.of(FactoryPack.ADMIN, FactoryPack.ORG_ADMIN) : List.of(pack);
    }

    /**
     * Reads the base pack with a key.
     *
     * @param key the pack key
     * @return the base pack
     * @throws PermissionRuleException with {@code NOT_FOUND} when no base pack has that key
     */
    public static FactoryPack byKey(String key) {
        for (FactoryPack pack : FactoryPack.values()) {
            if (pack.name().equals(key)) {
                return pack;
            }
        }
        throw new PermissionRuleException(PermissionRuleException.Rule.NOT_FOUND, Set.of(), "not found");
    }

    /**
     * Collects, per base pack, the codes the catalogue says a new permission is seeded into.
     *
     * @param catalog the loaded catalogue
     * @return codes by pack key; {@code ADMIN} defaults also reach {@code ORG_ADMIN}
     */
    // Each iteration needs its own object: it is the per-target working copy.
    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    public static Map<String, Set<String>> catalogDefaults(PermissionCatalog catalog) {
        Map<String, Set<String>> defaults = new HashMap<>();
        for (PermissionCatalog.Entry entry : catalog.entries()) {
            for (String key : entry.defaultPacks()) {
                for (FactoryPack pack : linked(FactoryPack.valueOf(key))) {
                    defaults.computeIfAbsent(pack.name(), ignored -> new HashSet<>()).add(entry.code());
                }
            }
        }
        return defaults;
    }
}
