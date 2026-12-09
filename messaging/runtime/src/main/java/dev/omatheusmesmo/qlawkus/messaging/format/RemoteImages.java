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

    private static final Pattern REMOTE = Pattern.compile("(?i)https?://\\S+");
    private static final Pattern INLINE_IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\(<?(\\S+?)>?(?:\\s+\"[^\"]*\")?\\)");
    private static final Pattern REFERENCE_IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\[([^\\]]+)\\]");
    private static final Pattern DEFINITION = Pattern.compile("^\\s{0,3}\\[([^\\]]+)\\]:\\s*<?(\\S+?)>?(?=\\s|$)", Pattern.MULTILINE);
    private static final Pattern FENCE = Pattern.compile("^\\s{0,3}(?:>\\s?)*\\s{0,3}(?:`{3,}|~{3,})[^`]*$");
    private static final Pattern CODE_SPAN = Pattern.compile("(`+)(.+?)\\1");

    private RemoteImages() {
    }

    /**
     * Returns the reply with every remote Markdown image replaced by a link that names the host. Text without a
     * remote image, including null and empty input, is returned unchanged.
     */
    public static String asLinks(String text) {
        if (text == null || text.isEmpty() || !text.contains("![")) {
            return text;
        }
        Map<String, String> remoteDefinitions = remoteDefinitions(text);
        StringBuilder out = new StringBuilder();
        boolean inFence = false;
        String[] lines = text.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (FENCE.matcher(line).find()) {
                inFence = !inFence;
            } else if (!inFence) {
                line = rewriteOutsideCodeSpans(line, remoteDefinitions);
            }
            out.append(line);
            if (index < lines.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static Map<String, String> remoteDefinitions(String text) {
        Map<String, String> definitions = new HashMap<>();
        Matcher matcher = DEFINITION.matcher(text);
        while (matcher.find()) {
            if (REMOTE.matcher(matcher.group(2)).matches()) {
                definitions.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2));
            }
        }
        return definitions;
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
            if (!REMOTE.matcher(url).matches()) {
                return matcher.group();
            }
            return "[image: " + host(url) + "](" + url + ")";
        });
        return replaceAll(REFERENCE_IMAGE, inline, matcher -> {
            String label = matcher.group(2);
            String url = remoteDefinitions.get(label.toLowerCase(Locale.ROOT));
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
            String host = URI.create(url).getHost();
            return host == null ? "remote" : host;
        } catch (IllegalArgumentException invalid) {
            return "remote";
        }
    }
}
