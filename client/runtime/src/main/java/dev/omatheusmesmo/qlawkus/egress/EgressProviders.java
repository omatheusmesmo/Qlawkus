package dev.omatheusmesmo.qlawkus.egress;

import java.util.List;
import java.util.stream.Stream;

import io.quarkus.arc.Arc;

/** Called from the HTTP client builder of LangChain4j, where the build adds the call. */
public final class EgressProviders {

    private EgressProviders() {
    }

    /** The providers of one client, with the filter that lists its requests. */
    public static List<Object> with(List<Object> providers) {
        if (providers.stream().anyMatch(EgressReportFilter.class::isInstance)) {
            return providers;
        }
        return Stream.concat(providers.stream(), Stream.of(Arc.container().instance(EgressReportFilter.class).get()))
                .toList();
    }
}
