package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** The decoded query of a consent URL, so a test can read {@code state}, {@code code_challenge} and the rest. */
final class ConsentQuery {

    private final Map<String, String> params = new LinkedHashMap<>();

    ConsentQuery(String consentUrl) {
        String query = URI.create(consentUrl).getRawQuery();
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            params.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
    }

    String get(String name) {
        return params.get(name);
    }

    boolean has(String name) {
        return params.containsKey(name);
    }
}
