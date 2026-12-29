package dev.omatheusmesmo.qlawkus.egress;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The host and the port of an address, and nothing else of it: the rest can carry private text or a key. */
record EgressTarget(String host, int port) {

    private static final int HTTP = 80;

    private static final int HTTPS = 443;

    /** {@link URI#getHost} is null for a name with an underscore, which a compose service can have. */
    private static final Pattern AUTHORITY = Pattern.compile("(\\[[^\\]]+\\]|[^:]+)(?::([0-9]{1,5}))?");

    /** Empty when {@code address} names no host. */
    static Optional<EgressTarget> of(URI address) {
        String text = address.getRawAuthority();
        if (text == null) {
            return Optional.empty();
        }
        Matcher authority = AUTHORITY.matcher(text.substring(text.lastIndexOf('@') + 1));
        if (!authority.matches()) {
            return Optional.empty();
        }
        int port = authority.group(2) == null ? standardPort(address) : Integer.parseInt(authority.group(2));
        return Optional.of(new EgressTarget(authority.group(1).toLowerCase(Locale.ROOT), port));
    }

    private static int standardPort(URI address) {
        return "http".equalsIgnoreCase(address.getScheme()) || "ws".equalsIgnoreCase(address.getScheme()) ? HTTP : HTTPS;
    }
}
