package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An address Google sent the browser to after consent, read for its {@code code}, {@code state} and
 * {@code error} parameters. The owner pastes it back when the browser could not reach this instance
 * (the redirect points at {@code localhost}, or at a host the phone cannot open).
 *
 * <p>
 * Only the path decides whether an address is the callback: the host is whatever the browser used,
 * and the scheme must be http or https. Nothing here logs or keeps the text it parses; {@code code} is a
 * credential until it is exchanged, so this record has no useful {@code toString}.
 */
record GoogleCallbackAddress(String path, String code, String state, String error, String errorDescription) {

    private static final Pattern ADDRESS = Pattern.compile("https?://[^\\s<>\"'()\\[\\]]+", Pattern.CASE_INSENSITIVE);

    /** Redacted on purpose: a record's default form would print the authorization code. */
    @Override
    public String toString() {
        return "GoogleCallbackAddress[path=" + path + "]";
    }

    /** Parses a single address, or returns empty when the text is not an http(s) address with a host. */
    static Optional<GoogleCallbackAddress> parse(String address) {
        if (address == null) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = URI.create(address.strip());
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            return Optional.empty();
        }
        Map<String, String> params = queryOf(uri.getRawQuery());
        String path = uri.getPath() == null ? "" : uri.getPath();
        return Optional.of(new GoogleCallbackAddress(path, params.get("code"), params.get("state"),
                params.get("error"), params.get("error_description")));
    }

    /**
     * The callback address inside a chat message, or empty when the message holds none. An address counts
     * only when its path is {@code redirectPath} and it carries a {@code code}, {@code state} or
     * {@code error} parameter, so a question that merely quotes the redirect URL stays an ordinary message.
     */
    static Optional<GoogleCallbackAddress> findIn(String text, String redirectPath) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        Matcher found = ADDRESS.matcher(text);
        while (found.find()) {
            Optional<GoogleCallbackAddress> candidate = parse(found.group());
            if (candidate.isPresent() && candidate.get().isCallbackOf(redirectPath)
                    && candidate.get().hasAnyParameter()) {
                return candidate;
            }
        }
        return Optional.empty();
    }

    /** The path of the configured redirect URI, which is the only path a pasted address may have. */
    static String pathOf(String redirectUri) {
        String path = URI.create(redirectUri).getPath();
        return path == null ? "" : path;
    }

    boolean isCallbackOf(String redirectPath) {
        return path.equals(redirectPath);
    }

    private boolean hasAnyParameter() {
        return code != null || state != null || error != null;
    }

    private static Map<String, String> queryOf(String rawQuery) {
        Map<String, String> params = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            params.putIfAbsent(decode(key).toLowerCase(Locale.ROOT), decode(value));
        }
        return params;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return value;
        }
    }
}
