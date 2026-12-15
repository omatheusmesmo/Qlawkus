package dev.omatheusmesmo.qlawkus.messaging.format;

import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns Markdown images that point at a remote address into plain links. A client that renders images loads them
 * without a click, so an image URL can carry private data out in its query string. The image becomes a link the
 * reader has to choose to follow. Fenced code blocks, inline code, data URIs and relative paths are left unchanged.
 */
public final class RemoteImages {

    /** An absolute http(s) URL, or a protocol-relative one that a client resolves to a remote host. */
    private static final Pattern REMOTE = Pattern.compile("(?i)(?:https?:)?[/\\\\]{2}\\S+");
    /** Alt text may hold one level of balanced brackets, as in {@code ![a [b]](url)}. */
    private static final String ALT = "((?:[^\\[\\]]|\\[[^\\[\\]]*\\])*)";
    private static final Pattern INLINE_IMAGE = Pattern.compile(
            "!\\[" + ALT + "\\]\\(\\s*<?(\\S+?)>?(?:\\s+(?:\"[^\"]*\"|'[^']*'|\\([^)]*\\)))?\\s*\\)");
    /** Full {@code ![alt][ref]}, collapsed {@code ![alt][]} and shortcut {@code ![alt]} references. */
    private static final Pattern REFERENCE_IMAGE = Pattern.compile("!\\[" + ALT + "\\](?:\\[([^\\]]*)\\]|(?![(\\[]))");
    /** A definition, also inside a blockquote, with the destination on the same or the next line. */
    private static final Pattern DEFINITION = Pattern.compile(
            "^(?:\\s{0,3}>)*\\s{0,3}\\[([^\\]]+)\\]:(?:\\s|>)*<?(\\S+?)>?(?=\\s|$)", Pattern.MULTILINE);
    private static final Pattern FENCE_OPEN = Pattern.compile("^\\s{0,3}(`{3,}|~{3,})(.*)$");
    private static final Pattern CODE_SPAN = Pattern.compile("(`+)(.+?)\\1");

    private RemoteImages() {
    }

    /**
     * Returns the reply with every remote Markdown image replaced by a link that names the host. Text without a
     * remote image, including null and empty input, is returned unchanged. When the structure is unclear the image is
     * converted: the cost is a changed code sample, the benefit is a closed leak.
     */
    public static String asLinks(String text) {
        if (text == null || text.isEmpty() || !text.contains("![")) {
            return text;
        }
        Map<String, String> remoteDefinitions = remoteDefinitions(text);
        StringBuilder out = new StringBuilder();
        Fence fence = null;
        String[] lines = text.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            int depth = quoteDepth(line);
            if (fence != null && depth < fence.depth) {
                // A fenced block cannot continue lazily, so a line that leaves the quote ends it
                fence = null;
            }
            if (fence != null) {
                if (fence.closedBy(stripQuotes(line, fence.depth))) {
                    fence = null;
                }
            } else {
                fence = Fence.opening(stripQuotes(line, depth), depth);
                if (fence == null) {
                    line = rewriteOutsideCodeSpans(line, remoteDefinitions);
                }
            }
            out.append(line);
            if (index < lines.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    private record Fence(char marker, int length, int depth) {

        static Fence opening(String line, int depth) {
            Matcher matcher = FENCE_OPEN.matcher(line);
            if (!matcher.matches()) {
                return null;
            }
            String run = matcher.group(1);
            if (run.charAt(0) == '`' && matcher.group(2).indexOf('`') >= 0) {
                // ```x``` on one line is a code span, not a fence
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

    private static Map<String, String> remoteDefinitions(String text) {
        Map<String, String> definitions = new HashMap<>();
        Matcher matcher = DEFINITION.matcher(text);
        while (matcher.find()) {
            if (isRemote(matcher.group(2))) {
                definitions.put(normalizeLabel(matcher.group(1)), matcher.group(2));
            }
        }
        return definitions;
    }

    private static String normalizeLabel(String label) {
        return label.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static boolean isRemote(String url) {
        return REMOTE.matcher(url).matches();
    }

    private static String rewriteOutsideCodeSpans(String line, Map<String, String> remoteDefinitions) {
        StringBuilder out = new StringBuilder();
        Matcher codeSpan = CODE_SPAN.matcher(line);
        int last = 0;
        while (codeSpan.find()) {
            out.append(rewriteImages(line.substring(last, codeSpan.start()), remoteDefinitions));
            out.append(codeSpan.group());
            last = codeSpan.end();
        }
        out.append(rewriteImages(line.substring(last), remoteDefinitions));
        return out.toString();
    }

    private static String rewriteImages(String segment, Map<String, String> remoteDefinitions) {
        String inline = replaceAll(INLINE_IMAGE, segment, matcher -> {
            String url = matcher.group(2);
            if (!isRemote(url)) {
                return matcher.group();
            }
            return "[image: " + host(url) + "](" + url + ")";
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
        try {
            String host = URI.create(url.startsWith("//") ? "https:" + url : url).getHost();
            return host == null ? "remote" : host;
        } catch (IllegalArgumentException invalid) {
            return "remote";
        }
    }
}
