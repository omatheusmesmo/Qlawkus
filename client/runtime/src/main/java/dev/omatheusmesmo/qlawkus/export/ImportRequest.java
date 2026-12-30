package dev.omatheusmesmo.qlawkus.export;

import java.util.Set;

/**
 * How the owner wants an archive imported.
 *
 * @param dryRun only says what would happen
 * @param replace makes the parts the archive has the only ones, instead of adding to what is here
 * @param confirm the token a trial of the same replacement gave, or {@code null}
 * @param included the parts to import of the ones that are left alone unless they are named
 */
public record ImportRequest(boolean dryRun, boolean replace, String confirm, Set<String> included) {

    public ImportRequest {
        included = Set.copyOf(included);
    }
}
