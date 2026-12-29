package dev.omatheusmesmo.qlawkus.tools.webfetch;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.http.PublicAddresses;
import io.quarkus.arc.DefaultBean;

/**
 * Decides whether a URL may be fetched on the owner's behalf. The first request and every redirect hop
 * pass through {@link #check} before a connection is opened: the scheme must be http or https, the URL
 * must carry no credentials, the host must not be on the blocked list, and every address it resolves to
 * must be public.
 *
 * <p>
 * A {@link DefaultBean} so the production rules hold unless a test profile supplies an alternative
 * that reaches a loopback test server; the protected constructor exists for that.
 */
@ApplicationScoped
@DefaultBean
public class FetchPolicy {

    private final Set<String> blocked;
    private final boolean allowLoopback;

    @Inject
    public FetchPolicy(WebFetchConfig config) {
        this(config.blockedDomains().orElse(List.of()), false);
    }

    protected FetchPolicy(Collection<String> blockedDomains, boolean allowLoopback) {
        this.blocked = blockedDomains.stream()
                .map(FetchPolicy::normalize)
                .filter(domain -> !domain.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.allowLoopback = allowLoopback;
    }

    /**
     * Refuses {@code uri} unless it may be fetched.
     *
     * @throws FetchRefusedException with the reason when the URL is refused
     * @throws IllegalStateException when the host cannot be resolved at all
     */
    public void check(URI uri) {
        resolve(uri);
    }

    /**
     * Applies the same rules as {@link #check} and returns the addresses it validated. The caller connects
     * to one of these and to nothing it resolves again, so a name that answers differently the second time
     * (DNS rebinding) cannot lead the connection somewhere the rules never saw.
     *
     * @throws FetchRefusedException with the reason when the URL is refused
     * @throws IllegalStateException when the host cannot be resolved at all
     */
    public InetAddress[] resolve(URI uri) {
        String scheme = uri.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
            throw new FetchRefusedException("Refused '" + scheme + "://" + uri.getHost()
                    + "': only http:// and https:// links are fetched.");
        }
        if (uri.getUserInfo() != null) {
            throw new FetchRefusedException("Refused a URL with credentials in it (host " + uri.getHost()
                    + "). Use the plain link without user:password.");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new FetchRefusedException("Refused '" + uri + "': the link has no host name.");
        }
        String name = normalize(host);
        if (isBlocked(name)) {
            throw new FetchRefusedException(
                    "Refused '" + uri + "': the domain is blocked by qlawkus.web-fetch.blocked-domains.");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(name);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Could not resolve host '" + name + "'.", e);
        }
        for (InetAddress address : addresses) {
            if (isBlocked(address.getHostAddress())) {
                throw new FetchRefusedException("Refused '" + uri + "': the address " + address.getHostAddress()
                        + " is blocked by qlawkus.web-fetch.blocked-domains.");
            }
            if (PublicAddresses.isPrivate(address) && !(allowLoopback && address.isLoopbackAddress())) {
                throw new FetchRefusedException("Refused '" + uri + "': host '" + name + "' resolves to a private "
                        + "or loopback address (" + address.getHostAddress() + "). Only public hosts are fetched.");
            }
        }
        return addresses;
    }

    private boolean isBlocked(String name) {
        return blocked.stream().anyMatch(domain -> name.equals(domain) || (!isAddress(domain) && name.endsWith("." + domain)));
    }

    private static boolean isAddress(String entry) {
        return entry.indexOf(':') >= 0 || entry.chars().allMatch(c -> c == '.' || Character.isDigit(c));
    }

    private static String normalize(String host) {
        String lower = host.strip().toLowerCase(Locale.ROOT);
        if (lower.startsWith("[") && lower.endsWith("]")) {
            lower = lower.substring(1, lower.length() - 1);
        }
        return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
    }
}
