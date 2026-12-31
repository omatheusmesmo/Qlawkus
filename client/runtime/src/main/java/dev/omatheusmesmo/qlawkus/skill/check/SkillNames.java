package dev.omatheusmesmo.qlawkus.skill.check;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.google.re2j.Pattern;

/** Tells a skill that borrows the name of another, or of a vendor, from one that only mentions it. */
final class SkillNames {

    private static final int LONG_ENOUGH_FOR_A_TYPO = 5;
    private static final Pattern NOT_A_LETTER = Pattern.compile("[^a-z0-9]");

    /** Who publishes for each vendor: the account on a code host, or the site. */
    private static final Map<String, Set<String>> VENDORS = Map.ofEntries(
            Map.entry("anthropic", Set.of("anthropics", "anthropic.com", "claude.com")),
            Map.entry("openai", Set.of("openai", "openai.com")),
            Map.entry("google", Set.of("google", "googleapis", "googleworkspace", "google-gemini", "googlecloudplatform",
                    "google.com", "google.dev")),
            Map.entry("microsoft", Set.of("microsoft", "azure", "microsoft.com")),
            Map.entry("github", Set.of("github", "github.blog")),
            Map.entry("aws", Set.of("aws", "awslabs", "aws-samples", "amazon.com")),
            Map.entry("cloudflare", Set.of("cloudflare", "cloudflare.com")),
            Map.entry("vercel", Set.of("vercel", "vercel-labs", "vercel.com")),
            Map.entry("stripe", Set.of("stripe", "stripe.com")),
            Map.entry("docker", Set.of("docker", "docker.com")),
            Map.entry("nvidia", Set.of("nvidia", "nvidia.com")),
            Map.entry("notion", Set.of("makenotion", "notion.com", "notion.so")),
            Map.entry("slack", Set.of("slackapi", "slack.com")),
            Map.entry("quarkus", Set.of("quarkusio", "quarkiverse", "quarkus.io")));

    private SkillNames() {
    }

    static boolean imitates(String name, Collection<String> bundled) {
        String folded = folded(name);
        return bundled.stream().map(SkillNames::folded).anyMatch(known -> known.equals(folded)
                || known.length() >= LONG_ENOUGH_FOR_A_TYPO && isOneEditAway(known, folded));
    }

    /** Whether a text in lower case says that a vendor made the skill, and the source is none of that vendor's. */
    static boolean claimsAVendor(String text, String source) {
        return VENDORS.entrySet().stream()
                .filter(vendor -> claims(vendor.getKey(), text))
                .anyMatch(vendor -> publishers(source).stream().noneMatch(publisher -> vendor.getValue().stream()
                        .anyMatch(own -> publisher.equals(own) || own.contains(".") && publisher.endsWith("." + own))));
    }

    private static boolean claims(String vendor, String text) {
        return Pattern.compile("\\bofficial[ -]" + vendor + "(?:[ -](?:agent[ -])?skills?\\b|\\z|[\\n.,;:!])"
                + "|\\b" + vendor + "[ -]official\\b"
                + "|\\b(?:made|built|written|maintained|published|provided|created)\\s+by\\s+(?:the\\s+)?" + vendor + "\\b")
                .matcher(text).find();
    }

    /** The host of a link and the first segment of its path, or the owner of a slug. */
    private static List<String> publishers(String source) {
        String lower = source.strip().toLowerCase(Locale.ROOT);
        if (!lower.contains("://")) {
            return List.of(lower.split("/", 2)[0]);
        }
        try {
            URI link = URI.create(lower);
            String[] path = link.getPath() == null ? new String[0] : link.getPath().split("/");
            String host = link.getHost() == null ? "" : link.getHost();
            boolean codeHost = host.endsWith("github.com") || host.endsWith("githubusercontent.com")
                    || host.endsWith("gitlab.com")
                    || host.endsWith("bitbucket.org");
            return codeHost && path.length > 1 ? List.of(path[1]) : List.of(host);
        } catch (IllegalArgumentException notALink) {
            return List.of();
        }
    }

    private static String folded(String name) {
        return NOT_A_LETTER.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("")
                .replace('0', 'o').replace('1', 'l').replace('i', 'l').replace('3', 'e').replace('5', 's');
    }

    private static boolean isOneEditAway(String one, String other) {
        String longer = one.length() >= other.length() ? one : other;
        String shorter = one.length() >= other.length() ? other : one;
        if (longer.length() - shorter.length() > 1) {
            return false;
        }
        int same = 0;
        while (same < shorter.length() && longer.charAt(same) == shorter.charAt(same)) {
            same++;
        }
        int next = longer.length() == shorter.length() ? same + 1 : same;
        return longer.substring(Math.min(same + 1, longer.length()))
                .equals(shorter.substring(Math.min(next, shorter.length())));
    }
}
