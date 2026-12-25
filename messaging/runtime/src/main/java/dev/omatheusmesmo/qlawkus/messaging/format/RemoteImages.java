package dev.omatheusmesmo.qlawkus.messaging.format;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns Markdown images that do not clearly point at a local resource into plain links. A client that renders images
 * loads them without a click, so an image URL can carry private data out in its query string. The image becomes a link
 * the reader has to choose to follow. Fenced code blocks and code spans are left unchanged, and so are destinations
 * that start with {@code /} (but not {@code //}), {@code ./}, {@code ../}, {@code #} or {@code data:}. Every other
 * destination, including bare relative paths and anything a renderer would only resolve after decoding entities or
 * escapes, is converted. Raw HTML such as {@code <img>} is not rewritten.
 *
 * <p>
 * The patterns run on one paragraph at a time, use possessive quantifiers and avoid loops over alternations,
 * which the JDK matcher recurses into once per character, so a long reply can neither exhaust the stack nor make the
 * matcher backtrack for long.
 */
public final class RemoteImages {

    /** Spaces and tabs, with at most one line ending and the blockquote markers that continue the container. */
    private static final String SPACE = "[ \\t\\r]*+(?:\\n(?:[ ]{0,3}>){0,16}+[ \\t\\r]*+)?+";
    /** Alt text may span lines and hold balanced brackets one level deep, as in {@code ![a [b]](url)}. */
    private static final String ALT = "([^\\[\\]]*+(?:\\[[^\\[\\]]*+\\][^\\[\\]]*+){0,16}+)";
    /** An angle destination, which may hold spaces, or a bare one with escapes and balanced parentheses. */
    private static final String DESTINATION = "(<[^<>\\n]*+>|[^\\s()\\\\]*+(?:(?:\\\\\\S|\\([^\\s()]*+\\))[^\\s()\\\\]*+){0,64}+)";
    private static final String TITLE = "(?:(?=\\s)" + SPACE + "(?:\"[^\"]*+\"|'[^']*+'|\\([^)]*+\\)))?+";
    private static final Pattern INLINE_IMAGE = Pattern.compile(
            "!\\[" + ALT + "\\]\\(" + SPACE + DESTINATION + TITLE + SPACE + "\\)");
    /** Full {@code ![alt][ref]}, collapsed {@code ![alt][]} and shortcut {@code ![alt]} references. */
    private static final Pattern REFERENCE_IMAGE = Pattern.compile("!\\[" + ALT + "\\](?:\\[([^\\]]*)\\]|(?![(\\[]))");
    /**
     * A definition, also inside a blockquote, with the destination on the same or the next line. CommonMark allows 999
     * characters in a label, and the limit keeps a line that never closes its bracket from being read to the end.
     */
    private static final Pattern DEFINITION = Pattern.compile(
            "^(?:[ ]{0,3}>){0,16}[ ]{0,3}\\[([^\\]]{1,999}+)\\]:[\\s>]*(<[^<>\\n]*>|\\S+)", Pattern.MULTILINE);
    private static final Pattern FENCE_OPEN = Pattern.compile("\\s{0,3}+(`{3,}+|~{3,}+)(.*)");
    private static final Pattern BACKTICKS = Pattern.compile("`++");
    private static final Pattern BLANK = Pattern.compile("[ \\t\\r>]*");
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(?:[xX]([0-9a-fA-F]{1,6})|([0-9]{1,7}));");
    private static final Pattern NAMED_ENTITY = Pattern.compile("&[A-Za-z][A-Za-z0-9]*;");
    private static final Pattern ESCAPE = Pattern.compile("\\\\(\\p{Punct})");
    private static final Pattern HOST = Pattern
            .compile("^(?i:[a-z][a-z0-9+.-]*:)?[/\\\\]{2}([^/\\\\?#\\s:@]+@)?([^/\\\\?#\\s:]+)");

    private static final int UNCLOSED = -1;

    private RemoteImages() {
    }

    /**
     * Returns the reply with every image that is not clearly local replaced by a link that names the host. Text
     * without such an image, including null and empty input, is returned unchanged. When the structure is unclear the
     * image is converted: the cost is a changed code sample, the benefit is a closed leak.
     */
    public static String asLinks(String text) {
        if (text == null || text.isEmpty() || !text.contains("![")) {
            return text;
        }
        List<Part> parts = split(text);
        Map<String, String> remoteDefinitions = new HashMap<>();
        for (Part part : parts) {
            if (part.prose()) {
                collectRemoteDefinitions(part.text(), remoteDefinitions);
            }
        }
        StringBuilder out = new StringBuilder();
        for (Part part : parts) {
            out.append(part.prose() ? rewriteOutsideCodeSpans(part.text(), remoteDefinitions) : part.text());
        }
        return out.toString();
    }

    /** A paragraph of prose, or a run of text that is left as written: fenced code and blank lines. */
    private record Part(String text, boolean prose) {
    }

    private static List<Part> split(String text) {
        List<Part> parts = new ArrayList<>();
        StringBuilder open = new StringBuilder();
        Fence fence = null;
        String[] lines = text.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            String ending = index < lines.length - 1 ? "\n" : "";
            int depth = quoteDepth(line);
            if (fence != null && depth < fence.depth) {
                fence = null;
            }
            if (fence == null) {
                fence = Fence.opening(stripQuotes(line, depth), depth);
                if (fence == null && !BLANK.matcher(line).matches()) {
                    open.append(line).append(ending);
                    continue;
                }
            } else if (fence.closedBy(stripQuotes(line, fence.depth))) {
                fence = null;
            }
            if (!open.isEmpty()) {
                parts.add(new Part(open.toString(), true));
                open.setLength(0);
            }
            parts.add(new Part(line + ending, false));
        }
        if (!open.isEmpty()) {
            parts.add(new Part(open.toString(), true));
        }
        return parts;
    }

    private record Fence(char marker, int length, int depth) {

        /** {@code ```x```} on one line is a code span, not a fence. */
        static Fence opening(String line, int depth) {
            Matcher matcher = FENCE_OPEN.matcher(line);
            if (!matcher.matches()) {
                return null;
            }
            String run = matcher.group(1);
            if (run.charAt(0) == '`' && matcher.group(2).indexOf('`') >= 0) {
                return null;
            }
            return new Fence(run.charAt(0), run.length(), depth);
        }

        /** A closing fence uses the same character, is at least as long and carries no info string. */
        boolean closedBy(String line) {
            Matcher matcher = FENCE_OPEN.matcher(line);
            return matcher.matches() && matcher.group(1).charAt(0) == marker && matcher.group(1).length() >= length
                    && matcher.group(2).isBlank();
        }
    }

    private static int quoteDepth(String line) {
        int depth = 0;
        int at = 0;
        while (true) {
            int spaces = 0;
            while (at < line.length() && line.charAt(at) == ' ' && spaces < 3) {
                at++;
                spaces++;
            }
            if (at < line.length() && line.charAt(at) == '>') {
                depth++;
                at++;
            } else {
                return depth;
            }
        }
    }

    private static String stripQuotes(String line, int depth) {
        int at = 0;
        for (int level = 0; level < depth; level++) {
            int spaces = 0;
            while (at < line.length() && line.charAt(at) == ' ' && spaces < 3) {
                at++;
                spaces++;
            }
            at++;
            if (at < line.length() && line.charAt(at) == ' ') {
                at++;
            }
        }
        return line.substring(Math.min(at, line.length()));
    }

    private static void collectRemoteDefinitions(String prose, Map<String, String> definitions) {
        Matcher matcher = DEFINITION.matcher(prose);
        while (matcher.find()) {
            String url = unwrap(matcher.group(2));
            if (!isLocal(url)) {
                definitions.putIfAbsent(normalizeLabel(matcher.group(1)), url);
            }
        }
    }

    private static String normalizeLabel(String label) {
        return label.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static String unwrap(String destination) {
        if (destination.length() >= 2 && destination.startsWith("<") && destination.endsWith(">")) {
            return destination.substring(1, destination.length() - 1);
        }
        return destination;
    }

    /**
     * Decides on the address a renderer would request: entities and backslash escapes are decoded, and tabs and line
     * breaks dropped, as a browser does. A named entity is not decoded here, so its destination counts as not local.
     */
    private static boolean isLocal(String destination) {
        String url = decode(destination).replaceAll("[\\t\\n\\r]", "").replaceFirst("^[\\x00-\\x20]+", "");
        if (url.isEmpty() || NAMED_ENTITY.matcher(url).find()) {
            return url.isEmpty();
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("data:") || url.startsWith("#") || url.startsWith("./") || url.startsWith("../")) {
            return true;
        }
        return url.startsWith("/") && !url.startsWith("//") && !url.startsWith("/\\");
    }

    private static String decode(String destination) {
        String escapes = ESCAPE.matcher(destination).replaceAll(match -> Matcher.quoteReplacement(match.group(1)));
        return NUMERIC_ENTITY.matcher(escapes).replaceAll(match -> {
            int codePoint;
            try {
                codePoint = match.group(1) != null ? Integer.parseInt(match.group(1), 16)
                        : Integer.parseInt(match.group(2));
            } catch (NumberFormatException invalid) {
                codePoint = 0xFFFD;
            }
            if (codePoint == 0 || !Character.isValidCodePoint(codePoint)) {
                codePoint = 0xFFFD;
            }
            return Matcher.quoteReplacement(new String(Character.toChars(codePoint)));
        });
    }

    /**
     * A code span opens with a whole run of backticks and ends at the next run of the same length; a run without one is
     * plain text. Paragraphs are split before this, so a span never crosses a blank line.
     */
    private static String rewriteOutsideCodeSpans(String text, Map<String, String> remoteDefinitions) {
        if (text.isEmpty()) {
            return text;
        }
        List<MatchResult> runs = BACKTICKS.matcher(text).results().toList();
        int[] closing = closingRuns(runs);
        StringBuilder out = new StringBuilder();
        int last = 0;
        int index = 0;
        while (index < runs.size()) {
            if (closing[index] != UNCLOSED) {
                int start = runs.get(index).start();
                index = closing[index];
                int end = runs.get(index).end();
                out.append(rewriteImages(text.substring(last, start), remoteDefinitions)).append(text, start, end);
                last = end;
            }
            index++;
        }
        out.append(rewriteImages(text.substring(last), remoteDefinitions));
        return out.toString();
    }

    /** For each run, the index of the next one with the same length, found in one pass from the end. */
    private static int[] closingRuns(List<MatchResult> runs) {
        int[] closing = new int[runs.size()];
        Map<Integer, Integer> nextByLength = new HashMap<>();
        for (int index = runs.size() - 1; index >= 0; index--) {
            Integer next = nextByLength.put(runs.get(index).group().length(), index);
            closing[index] = next == null ? UNCLOSED : next;
        }
        return closing;
    }

    private static String rewriteImages(String segment, Map<String, String> remoteDefinitions) {
        String inline = replaceAll(INLINE_IMAGE, segment, matcher -> {
            String destination = matcher.group(2);
            String url = unwrap(destination);
            if (isLocal(url)) {
                return matcher.group();
            }
            String target = url.chars().anyMatch(Character::isWhitespace) ? "<" + url + ">" : url;
            return "[image: " + host(url) + "](" + target + ")";
        });
        return replaceAll(REFERENCE_IMAGE, inline, matcher -> {
            String ref = matcher.group(2);
            String label = ref == null || ref.isBlank() ? matcher.group(1) : ref;
            String url = remoteDefinitions.get(normalizeLabel(label));
            if (url == null) {
                return matcher.group();
            }
            return "[image: " + host(url) + "][" + label + "]";
        });
    }

    private static String replaceAll(Pattern pattern, String input, Function<Matcher, String> replacement) {
        Matcher matcher = pattern.matcher(input);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            out.append(input, last, matcher.start());
            out.append(replacement.apply(matcher));
            last = matcher.end();
        }
        out.append(input.substring(last));
        return out.toString();
    }

    private static String host(String url) {
        Matcher matcher = HOST.matcher(decode(url).replaceAll("[\\t\\n\\r]", "").strip());
        return matcher.find() ? matcher.group(2).toLowerCase(Locale.ROOT) : "remote";
    }
}
