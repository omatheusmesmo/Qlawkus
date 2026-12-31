package dev.omatheusmesmo.qlawkus.export;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which files of another agent hold what it remembered. They are known by their documented place in its folder, wherever
 * that folder is in the archive, and never by what is in them. Everything else is left out by name.
 */
final class ForeignFiles {

    private static final String METADATA_OF_MACOS = "__MACOSX/";
    private static final Set<String> PLACES = Set.of("memory", "memories", "workspace");
    private static final String WORKSPACE = "workspace/";
    private static final Pattern MEMORY = Pattern.compile("(?:memories/)?(?:MEMORY|USER)\\.md|memory/.+\\.md");
    private static final Pattern DAILY = Pattern.compile("memory/(?:.*/)?\\d{4}-\\d{2}-\\d{2}[^/]*\\.md");

    private record Reason(Pattern path, String text) {
    }

    private static final List<Reason> REASONS = List.of(
            reason("daily notes are not imported", DAILY.pattern()),
            reason("credentials are not imported", "(?:.*/)?(?:\\.env.*|auth[^/]*\\.json|credentials(?:/.*|[^/]*))"),
            reason("schedules are not imported", "(?:.*/)?(?:HEARTBEAT\\.md|cron/.*|jobs\\.json)"),
            reason("settings and permissions are not imported",
                    "(?:.*/)?(?:settings[^/]*\\.json|openclaw\\.json|config\\.(?:ya?ml|json|toml))"),
            reason("instructions for the other agent are not imported",
                    "(?:.*/)?(?:AGENTS|CLAUDE|GEMINI|TOOLS|BOOT|BOOTSTRAP)\\.md"));

    private static final String UNKNOWN = "this release does not read it";

    private final String folder;

    private ForeignFiles(String folder) {
        this.folder = folder;
    }

    static ForeignFiles in(Collection<String> names) {
        List<String> tops = names.stream().filter(name -> !name.startsWith(METADATA_OF_MACOS))
                .map(name -> name.substring(0, name.indexOf('/') + 1)).distinct().toList();
        boolean wrapped = tops.size() == 1 && !tops.getFirst().isEmpty()
                && !PLACES.contains(tops.getFirst().substring(0, tops.getFirst().length() - 1));
        return new ForeignFiles(wrapped ? tops.getFirst() : "");
    }

    boolean isMemory(String name) {
        String place = place(name);
        return MEMORY.matcher(place).matches() && REASONS.stream().noneMatch(reason -> reason.path().matcher(place).matches());
    }

    /** Why a file that holds no memory is not read. */
    String whyNot(String name) {
        String place = place(name);
        Optional<Reason> known = REASONS.stream().filter(reason -> reason.path().matcher(place).matches()).findFirst();
        return known.map(Reason::text).orElse(UNKNOWN);
    }

    private String place(String name) {
        String inside = name.startsWith(folder) ? name.substring(folder.length()) : name;
        return inside.startsWith(WORKSPACE) ? inside.substring(WORKSPACE.length()) : inside;
    }

    private static Reason reason(String text, String path) {
        return new Reason(Pattern.compile(path), text);
    }
}
