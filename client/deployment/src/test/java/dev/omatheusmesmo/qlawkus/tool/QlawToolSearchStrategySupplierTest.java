package dev.omatheusmesmo.qlawkus.tool;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.service.tool.search.ToolSearchStrategy;
import dev.langchain4j.service.tool.search.vector.VectorToolSearchStrategy;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import io.quarkiverse.langchain4j.RegisterAiService;

class QlawToolSearchStrategySupplierTest {

    @Test
    void disabledSearchDoesNotUseTheEmbeddingModel() {
        EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
        QlawToolSearchStrategySupplier supplier = supplier(false, embeddingModel);

        assertNull(supplier.get());
        verifyNoInteractions(embeddingModel);
    }

    @Test
    void enabledSearchUsesTheExistingEmbeddingModel() {
        QlawToolSearchStrategySupplier supplier = supplier(true, mock(EmbeddingModel.class));

        assertInstanceOf(VectorToolSearchStrategy.class, supplier.get());
    }

    @Test
    void onlyTheAgentServiceExplicitlySelectsTheSupplier() {
        assertEquals(QlawToolSearchStrategySupplier.class,
                AgentService.class.getAnnotation(RegisterAiService.class).toolSearchStrategySupplier());
        assertFalse(ToolSearchStrategy.class.isAssignableFrom(QlawToolSearchStrategySupplier.class),
                "a global strategy bean would silently enable search on unrelated AI services");
    }

    private static QlawToolSearchStrategySupplier supplier(boolean enabled, EmbeddingModel embeddingModel) {
        AgentConfig config = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        when(config.toolSearch().enabled()).thenReturn(enabled);
        return new QlawToolSearchStrategySupplier(config, embeddingModel);
    }
}
