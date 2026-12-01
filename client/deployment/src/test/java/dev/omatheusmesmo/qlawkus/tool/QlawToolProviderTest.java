package dev.omatheusmesmo.qlawkus.tool;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import dev.omatheusmesmo.qlawkus.metrics.MeteredToolExecutor;
import java.util.Map;
import dev.omatheusmesmo.qlawkus.tool.quarantine.ToolQuarantine;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class QlawToolProviderTest {

    @Inject
    QlawToolProvider provider;

    @Inject
    ToolQuarantine quarantine;

    @Inject
    AgentDeliveryContext delivery;

    @ApplicationScoped
    static class VetoForOneConversation implements ToolCallVeto {

        static final String VETOED = "qlawkus-vetoed-by-test";
        static final String REFUSAL = "Not run: the conversation was stopped by the test.";

        @Override
        public Optional<String> refusal(String memoryId) {
            return VETOED.equals(memoryId) ? Optional.of(REFUSAL) : Optional.empty();
        }
    }

    @Test
    void provideTools_returnsEmptyWhenNoExtensionTools() {
        QlawToolProvider emptyProvider = new QlawToolProvider();
        @SuppressWarnings("unchecked")
        Instance<Object> unsatisfied = Mockito.mock(Instance.class);
        Mockito.when(unsatisfied.isUnsatisfied()).thenReturn(true);

        emptyProvider.extensionTools = unsatisfied;
        @SuppressWarnings("unchecked")
        Instance<QlawToolContributor> noContributors = Mockito.mock(Instance.class);
        Mockito.when(noContributors.isUnsatisfied()).thenReturn(true);
        emptyProvider.contributors = noContributors;

        ToolProviderResult result = emptyProvider.provideTools(null);

        assertTrue(result.tools().isEmpty());
    }

    @Test
    void clawToolProviderSupplier_resolvesProviderFromArc() {
        QlawToolProviderSupplier supplier = new QlawToolProviderSupplier();
        ToolProvider resolved = supplier.get();

        assertNotNull(resolved);
        assertInstanceOf(QlawToolProvider.class, resolved);
    }

    @Test
    void toolsAreMeteredButNotTracedWithoutATracer() {
        ToolProviderResult result = provider.provideTools(null);

        assertFalse(result.tools().isEmpty(), "the client ships its own tools, so there is one to check");
        result.tools().values().forEach(executor -> assertInstanceOf(MeteredToolExecutor.class, executor,
                "with no tracing extension present there is nothing to export a span to"));
    }

    @Test
    void aQuarantinedToolLeavesTheCatalogUntilItIsReleased() {
        String name = provider.provideTools(null).tools().keySet().stream().map(spec -> spec.name()).sorted()
                .findFirst().orElseThrow();
        try {
            for (int i = 0; i < 5; i++) {
                quarantine.recordFailure(name);
            }

            assertFalse(names().contains(name), "the model must not be offered a tool that keeps failing");

            quarantine.release(name);

            assertTrue(names().contains(name));
        } finally {
            quarantine.release(name);
        }
    }

    @Test
    void everyToolOfAVetoedConversationIsRefusedBeforeItRuns() {
        try {
            delivery.set(VetoForOneConversation.VETOED, null, null);

            provider.provideTools(null).tools().forEach((spec, executor) -> {
                ToolExecutionRequest request = ToolExecutionRequest.builder().id("1").name(spec.name())
                        .arguments("{}").build();
                assertEquals(VetoForOneConversation.REFUSAL, executor.execute(request, VetoForOneConversation.VETOED),
                        spec.name() + " ran although its conversation was vetoed");
            });
        } finally {
            delivery.clear();
        }
    }

    @Test
    void aVetoedCallIsLoggedAndMeteredAsRefused() {
        String name = provider.provideTools(null).tools().keySet().stream().map(spec -> spec.name()).sorted()
                .findFirst().orElseThrow();
        ToolExecutionRequest request = ToolExecutionRequest.builder().id("1").name(name).arguments("{}").build();
        try {
            delivery.set(VetoForOneConversation.VETOED, null, null);
            ToolExecutor executor = provider.provideTools(null).tools().entrySet()
                    .stream().filter(entry -> entry.getKey().name().equals(name)).map(Map.Entry::getValue)
                    .findFirst().orElseThrow();

            try (CapturedLogs logs = new CapturedLogs()) {
                executor.execute(request, VetoForOneConversation.VETOED);

                String line = logs.info().stream().map(record -> record.getMessage())
                        .filter(message -> message.startsWith("Tool call " + name + " "))
                        .findFirst().orElseThrow();
                assertTrue(line.contains("outcome=refused"), line);
            }
        } finally {
            delivery.clear();
        }
    }

    private Set<String> names() {
        return provider.provideTools(null).tools().keySet().stream().map(spec -> spec.name())
                .collect(Collectors.toSet());
    }
}
