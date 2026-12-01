package dev.omatheusmesmo.qlawkus.rest;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/**
 * Decides whether a request proves it was not started by another site. A browser holding the owner's
 * cached Basic credentials sends them on a form {@code POST} that any page can submit, so the console and
 * the admin API accept a state-changing request only when the browser's own metadata says it came from
 * this origin. Nothing is a secret here: the headers are set by the browser and a page cannot forge them.
 * A client that sends neither header (curl, a script) is not a browser acting for another site and passes.
 */
final class CrossSitePolicy {

    private static final Set<String> STATE_CHANGING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> GUARDED_PREFIXES = Set.of("/console", "/api/admin", "/api/chat");
    private static final String SAME_ORIGIN = "same-origin";

    private CrossSitePolicy() {
    }

    /** Whether {@code method} on {@code path} is a state-changing call to the console or the admin API. */
    static boolean guards(String method, String path) {
        if (method == null || path == null || !STATE_CHANGING.contains(method.toUpperCase(Locale.ROOT))) {
            return false;
        }
        return GUARDED_PREFIXES.stream().anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    /**
     * Whether the request may proceed. {@code secFetchSite} and {@code origin} are the raw header values
     * (null when absent) and {@code authority} is the host and port the request was addressed to.
     */
    static boolean allowed(String secFetchSite, String origin, String authority) {
        if (secFetchSite != null && !SAME_ORIGIN.equalsIgnoreCase(secFetchSite.trim())) {
            return false;
        }
        return origin == null || sameAuthority(origin.trim(), authority);
    }

    private static boolean sameAuthority(String origin, String authority) {
        if (authority == null || authority.isBlank()) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (IllegalArgumentException e) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null || uri.getRawAuthority() == null) {
            return false;
        }
        String lower = scheme.toLowerCase(Locale.ROOT);
        if (!lower.equals("http") && !lower.equals("https")) {
            return false;
        }
        return uri.getRawAuthority().equalsIgnoreCase(authority.trim());
    }
}
