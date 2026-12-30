package dev.omatheusmesmo.qlawkus.cognition;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** The shape the model writes a skill in: {@code KEY: value} lines, a line with three dashes, and the steps. */
record SkillText(Map<String, String> headers, String steps) {

    private static final String SEPARATOR = "---";

    static SkillText of(String answer) {
        List<String> lines = answer.lines().toList();
        int separator = lines.stream().map(String::strip).toList().indexOf(SEPARATOR);
        int end = separator < 0 ? lines.size() : separator;
        Map<String, String> headers = new HashMap<>();
        for (String line : lines.subList(0, end)) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.putIfAbsent(line.substring(0, colon).strip().toUpperCase(Locale.ROOT),
                        line.substring(colon + 1).strip());
            }
        }
        String steps = separator < 0 ? "" : String.join("\n", lines.subList(separator + 1, lines.size())).strip();
        return new SkillText(headers, steps);
    }

    /** The value of a line, empty when the line is missing or has none. */
    Optional<String> header(String key) {
        return Optional.ofNullable(headers.get(key)).filter(value -> !value.isEmpty());
    }
}
