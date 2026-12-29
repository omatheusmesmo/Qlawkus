package dev.omatheusmesmo.qlawkus.egress;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.microprofile.config.ConfigProvider;

import io.quarkus.restclient.config.RestClientsConfig;
import io.quarkus.restclient.config.RestClientsConfig.RestClientConfig;
import io.smallrye.config.SmallRyeConfig;

/**
 * The addresses of the REST clients declared in code. The code or the owner's configuration fixes each one, so the model
 * has no say in it. The build leaves out a client that is given its address on each call, such as the one that downloads
 * attachments: what its configuration holds is only there to fill a required value.
 */
public class FixedRestClients implements EgressEndpoints {

    private final Map<String, String> declared;

    private volatile List<URI> resolved;

    /**
     * @param declared the address in the code by the name of the client interface, empty when it has none
     */
    public FixedRestClients(Map<String, String> declared) {
        this.declared = Map.copyOf(declared);
    }

    @Override
    public List<URI> endpoints() {
        List<URI> known = resolved;
        if (known == null) {
            Map<String, RestClientConfig> configured = ConfigProvider.getConfig().unwrap(SmallRyeConfig.class)
                    .getConfigMapping(RestClientsConfig.class).clients();
            known = EgressEndpoints.addresses(declared.entrySet().stream()
                    .flatMap(client -> address(Optional.ofNullable(configured.get(client.getKey())), client.getValue())
                            .stream()));
            resolved = known;
        }
        return known;
    }

    /** In the order Quarkus looks for it. */
    private static Optional<String> address(Optional<RestClientConfig> configured, String declared) {
        return configured.flatMap(RestClientConfig::overrideUri)
                .or(() -> configured.flatMap(RestClientConfig::uriReload))
                .or(() -> configured.flatMap(RestClientConfig::urlReload))
                .or(() -> Optional.of(declared).filter(address -> !address.isBlank()));
    }
}
