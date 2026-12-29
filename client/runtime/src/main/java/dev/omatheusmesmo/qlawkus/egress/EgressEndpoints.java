package dev.omatheusmesmo.qlawkus.egress;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;

/**
 * Addresses a module sends requests to because the owner configured them or because its code fixes them, such as the
 * model provider. They need no entry in {@code qlawkus.egress.allow}. Never return an address the model chose.
 */
public interface EgressEndpoints {

    /**
     * Only the host and the port count. It is asked for each request, possibly on an event loop, so answer from memory.
     */
    List<URI> endpoints();

    /** The addresses in {@code configured}, without a malformed one, which the client that uses it reports. */
    static List<URI> addresses(Stream<String> configured) {
        return configured.flatMap(address -> {
            try {
                return Stream.of(URI.create(address.strip()));
            } catch (IllegalArgumentException malformed) {
                return Stream.empty();
            }
        }).distinct().toList();
    }
}
