package dev.omatheusmesmo.qlawkus.tool;

import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.service.tool.ToolProvider;
import io.quarkus.arc.Arc;

@ApplicationScoped
public class QlawToolProviderSupplier implements Supplier<ToolProvider> {

    @Override
    public ToolProvider get() {
        return Arc.container().instance(QlawToolProvider.class).get();
    }
}
