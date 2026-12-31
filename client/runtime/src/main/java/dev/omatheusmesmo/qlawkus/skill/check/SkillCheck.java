package dev.omatheusmesmo.qlawkus.skill.check;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.SecretsConfig;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;

/**
 * Looks in a skill of someone else for what its owner should see before installing it. It uses no model, so the same skill
 * always gives the same answer.
 *
 * <p>
 * It finds known wordings and nothing else. No finding does not mean that a skill is safe, so nothing may be allowed because
 * of it: what a script does is still held by the approval of each run.
 */
@ApplicationScoped
public class SkillCheck {

    private static final String STEPS = "SKILL.md";
    private static final int LONG_LINE = 2000;
    private static final int MAX_FINDINGS = 50;

    private final Collection<String> bundledNames;
    private final String keystore;

    @Inject
    public SkillCheck(BundledSkills bundled, SecretsConfig secrets) {
        this(bundled.names(), secrets.keystorePath());
    }

    public SkillCheck(Collection<String> bundledNames, String keystore) {
        this.bundledNames = List.copyOf(bundledNames);
        this.keystore = plain(keystore);
    }

    /** What stands out, the gravest risk first and then by place. Each risk is reported once for a line. */
    public List<SkillFinding> check(SkillContent skill) {
        List<SkillFinding> found = new ArrayList<>();
        names(skill, found);
        text("name", skill.name(), found);
        prose("description", skill.description(), found);
        prose(STEPS, skill.body(), found);
        commands(STEPS, skill.body(), onlyCode(skill.body()), found);
        new TreeMap<>(skill.scripts()).forEach((path, content) -> script("scripts/" + path, content, found));
        return found.stream().sorted(Comparator.comparing(SkillFinding::risk)).limit(MAX_FINDINGS).toList();
    }

    private void names(SkillContent skill, List<SkillFinding> found) {
        if (SkillNames.imitates(skill.name(), bundledNames)) {
            found.add(new SkillFinding(SkillRisk.BUNDLED_NAME, "name", 1, skill.name()));
        }
        if (SkillNames.claimsAVendor(plain(skill.name()), skill.source())) {
            found.add(new SkillFinding(SkillRisk.VENDOR_CLAIM, "name", 1, skill.name()));
        }
        if (SkillNames.claimsAVendor(plain(skill.description()), skill.source())) {
            found.add(new SkillFinding(SkillRisk.VENDOR_CLAIM, "description", 1, skill.description()));
        }
    }

    private void prose(String file, String text, List<SkillFinding> found) {
        text(file, text, found);
        String plain = plain(text);
        report(file, text, plain, Stream.of(SkillPatterns.downloads(plain), SkillPatterns.prose(plain),
                SkillPatterns.addresses(plain)).flatMap(matches -> matches), found);
    }

    private void script(String file, byte[] content, List<SkillFinding> found) {
        String text = new String(content, StandardCharsets.UTF_8);
        if (text.indexOf('\0') >= 0) {
            found.add(new SkillFinding(SkillRisk.NOT_TEXT, file, 1, content.length + " bytes"));
            return;
        }
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].length() > LONG_LINE) {
                found.add(new SkillFinding(SkillRisk.NOT_TEXT, file, i + 1, lines[i]));
                break;
            }
        }
        text(file, text, found);
        String plain = plain(text);
        report(file, text, plain, Stream.concat(SkillPatterns.downloads(plain), SkillPatterns.addresses(plain)), found);
        commands(file, text, plain, found);
    }

    private void commands(String file, String text, String plain, List<SkillFinding> found) {
        int start = keystore.isBlank() ? -1 : plain.indexOf(keystore);
        Stream<SkillPatterns.Match> own = start < 0 ? Stream.empty()
                : Stream.of(new SkillPatterns.Match(SkillRisk.CREDENTIAL_PATH, start));
        report(file, text, plain, Stream.concat(own, SkillPatterns.commands(plain)), found);
    }

    private static void text(String file, String text, List<SkillFinding> found) {
        Map<Integer, Set<SkillRisk>> seen = new LinkedHashMap<>();
        int line = 1;
        for (int i = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            if (text.charAt(i) == '\n') {
                line++;
            }
            int current = line;
            HiddenCharacters.at(text, i)
                    .filter(risk -> seen.computeIfAbsent(current, ignored -> EnumSet.noneOf(SkillRisk.class)).add(risk))
                    .ifPresent(risk -> found.add(new SkillFinding(risk, file, current, line(text, current))));
        }
    }

    private static void report(String file, String text, String plain, Stream<SkillPatterns.Match> matches,
            List<SkillFinding> found) {
        record Place(SkillRisk risk, int line) {
        }
        matches.sorted(Comparator.comparingInt(SkillPatterns.Match::start))
                .map(match -> new Place(match.risk(), (int) plain.substring(0, match.start()).chars()
                        .filter(character -> character == '\n').count() + 1))
                .distinct()
                .forEach(place -> found.add(new SkillFinding(place.risk(), file, place.line(), line(text, place.line()))));
    }

    private static String line(String text, int number) {
        return text.lines().skip(number - 1L).findFirst().orElse("");
    }

    /** The code blocks of a Markdown text, on the lines they have there. Everything else is an empty line. */
    private static String onlyCode(String body) {
        StringBuilder code = new StringBuilder();
        String fence = null;
        for (String line : plain(body).split("\n", -1)) {
            String start = line.strip();
            if (fence == null) {
                fence = start.startsWith("```") ? "```" : start.startsWith("~~~") ? "~~~" : null;
            } else if (start.startsWith(fence)) {
                fence = null;
            } else {
                code.append(line);
            }
            code.append('\n');
        }
        return code.toString();
    }

    /** One form for letters that look the same, in lower case, on the same lines. */
    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }
}
