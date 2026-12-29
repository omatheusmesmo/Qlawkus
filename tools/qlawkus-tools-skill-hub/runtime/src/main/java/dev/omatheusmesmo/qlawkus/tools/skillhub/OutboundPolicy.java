package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.http.PublicAddresses;
import io.quarkus.arc.DefaultBean;

/**
 * Decides whether a URL may be fetched on the owner's behalf. Every request the skill hub makes, the
 * first one and each redirect hop, is checked here before a connection is opened: the scheme must be
 * https, the URL must carry no credentials, and every address the host resolves to must be public.
 *
 * <p>
 * A {@link DefaultBean} so the production rules hold unless a test profile supplies an alternative
 * that is explicitly lenient for a local WireMock server; the protected constructor exists for that.
 */
@ApplicationScoped
@DefaultBean
public class OutboundPolicy {

    private final boolean httpsOnly;
    private final boolean allowLoopback;

    public OutboundPolicy() {
        this(true, false);
    }

    protected OutboundPolicy(boolean httpsOnly, boolean allowLoopback) {
        this.httpsOnly = httpsOnly;
        this.allowLoopback = allowLoopback;
    }

    /**
     * Refuses {@code uri} unless it may be fetched.
     *
     * @throws IllegalArgumentException with the reason when the URL is refused
     * @throws IllegalStateException when the host cannot be resolved at all
     */
    public void check(URI uri) {
        if (httpsOnly && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("Refused '" + uri.getScheme() + "://" + uri.getHost()
                    + "': only https:// links are fetched.");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("Refused a URL with credentials in it (host " + uri.getHost()
                    + "). Paste the plain link without user:password.");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Refused '" + uri + "': the link has no host name.");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Could not resolve host '" + host + "' for " + uri + ".", e);
        }
        for (InetAddress address : addresses) {
            if (PublicAddresses.isPrivate(address) && !(allowLoopback && address.isLoopbackAddress())) {
                throw new IllegalArgumentException("Refused '" + uri + "': host '" + host + "' resolves to a private "
                        + "or loopback address (" + address.getHostAddress() + "). Only public hosts are fetched.");
            }
        }
    }
}
