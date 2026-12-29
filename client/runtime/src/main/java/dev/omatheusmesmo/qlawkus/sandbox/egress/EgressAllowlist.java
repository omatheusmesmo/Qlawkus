package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A list of hosts that can be reached. An entry is a host name, or {@code *.} and the domain it stands below, with an
 * optional port.
 */
public final class EgressAllowlist {

    private static final Pattern ENTRY = Pattern.compile("(\\*\\.)?([a-z0-9_.-]+)(?::([0-9]{1,5}))?");

    private static final Pattern LABEL = Pattern.compile("[a-z0-9_](?:[a-z0-9_-]{0,61}[a-z0-9_])?");

    private static final Pattern NUMBER = Pattern.compile("[0-9]+|0x[0-9a-f]*");

    private static final int HTTP = 80;

    private static final int HTTPS = 443;

    private static final int LAST_PORT = 65535;

    private final List<Entry> entries;

    private EgressAllowlist(List<Entry> entries) {
        this.entries = entries;
    }

    /**
     * @param key the configuration key the entries come from, named when one is refused
     * @throws IllegalArgumentException when an entry is not a host, or stands for a whole top level domain
     */
    public static EgressAllowlist of(String key, Collection<String> entries) {
        return new EgressAllowlist(entries.stream()
                .map(text -> find(text).orElseThrow(() -> refused(key, text))).toList());
    }

    public boolean allows(String host, int port) {
        String name = normalize(host);
        return entries.stream().anyMatch(entry -> entry.matches(name, port));
    }

    /** Lower case, without the dot that ends a fully qualified name. */
    static String normalize(String host) {
        String lower = host.strip().toLowerCase(Locale.ROOT);
        return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
    }

    /**
     * A name below a top level domain. One that ends in a number is an address, in any of the forms a resolver takes for
     * one, such as {@code 127.1} or {@code 0x7f000001}.
     */
    private static boolean isHostName(String name) {
        List<String> labels = List.of(name.split("\\.", -1));
        return labels.size() > 1 && labels.stream().allMatch(label -> LABEL.matcher(label).matches())
                && !NUMBER.matcher(labels.getLast()).matches();
    }

    /** Whether {@code text} can stand in a list. */
    static boolean isEntry(String text) {
        return find(text).isPresent();
    }

    private static Optional<Entry> find(String text) {
        Matcher entry = ENTRY.matcher(normalize(text));
        if (!entry.matches() || !isHostName(entry.group(2))) {
            return Optional.empty();
        }
        OptionalInt port = entry.group(3) == null ? OptionalInt.empty() : OptionalInt.of(Integer.parseInt(entry.group(3)));
        if (port.isPresent() && (port.getAsInt() == 0 || port.getAsInt() > LAST_PORT)) {
            return Optional.empty();
        }
        return Optional.of(new Entry(entry.group(2), entry.group(1) != null, port));
    }

    private static IllegalArgumentException refused(String key, String text) {
        return new IllegalArgumentException("'" + text + "' is not a host of " + key + ". "
                + "Write a name such as example.com, *.example.com or example.com:8443");
    }

    private record Entry(String domain, boolean below, OptionalInt port) {

        boolean matches(String name, int asked) {
            boolean samePort = port.isPresent() ? port.getAsInt() == asked : asked == HTTPS || asked == HTTP;
            return samePort && (below ? name.endsWith("." + domain) : name.equals(domain));
        }
    }
}
