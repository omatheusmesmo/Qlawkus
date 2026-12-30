package dev.omatheusmesmo.qlawkus.export;

import java.util.Set;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.secrets.SecretPropertyCatalog;

/**
 * Which settings an archive may bring. The rest guards the agent, or says where it runs, and is changed only on the agent
 * itself. The list names what may come in, so that a setting nobody thought of stays out.
 */
final class ImportableSettings {

    private static final Set<String> ROOTS = Set.of("activity", "agent", "attachments", "brag", "brand", "console",
            "consolidator", "cost", "decision", "facts", "google", "heartbeat", "memory-curation", "memory-review",
            "messaging", "model", "reply-language", "routines", "self-observe", "skills", "specialists",
            "startup-thought", "web-search");

    private static final Pattern GUARDS = Pattern.compile(
            "qlawkus\\.messaging\\.auth\\..*|qlawkus\\.console\\.session\\..*|qlawkus\\.specialists\\.allowed-models|"
                    + ".*[.-]approval|.*\\.unattended|.*\\.allowed-origins");

    private static final Pattern PLACES = Pattern.compile(".*[.-](url|root|roots|file|path|dir)");

    private ImportableSettings() {
    }

    static boolean includes(String property) {
        String[] parts = property.split("\\.", 3);
        return parts.length == 3 && parts[0].equals("qlawkus") && ROOTS.contains(parts[1])
                && !SecretPropertyCatalog.isSecret(property) && !GUARDS.matcher(property).matches()
                && !PLACES.matcher(property).matches();
    }
}
