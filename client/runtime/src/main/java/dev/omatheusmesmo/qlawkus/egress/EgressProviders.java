package dev.omatheusmesmo.qlawkus.egress;

import java.util.List;
import java.util.stream.Stream;

import io.quarkus.arc.Arc;

/** Called from the HTTP client builder of LangChain4j, where the build adds the call. */
public final class EgressProviders {

    private EgressProviders() {
    }

    /** The providers of one client, with the filter that checks and lists its requests. */
    public static List<Object> with(List<Object> providers) {
        if (providers.stream().anyMatch(EgressFilter.class::isInstance)) {
            return providers;
        }
        return Stream.concat(providers.stream(), Stream.of(Arc.container().instance(EgressFilter.class).get()))
                .toList();
    }
}
