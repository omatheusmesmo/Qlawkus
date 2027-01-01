package dev.omatheusmesmo.qlawkus.deployment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.jboss.jandex.DotName;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.model.ModelTier;
import dev.omatheusmesmo.qlawkus.model.OpenAiTierSource;
import dev.omatheusmesmo.qlawkus.model.PrimaryEmbedding;
import io.quarkiverse.langchain4j.ModelName;

class RequireModelTiersTest {

    private static final String DECLARED = OpenAiTierSource.class.getName();
    private static final String OTHER = AgentRunner.class.getName();
    private static final Set<String> ALLOWED = Set.of(DECLARED);

    @Test
    void aModelTakenByNameIsRefused() {
        assertTrue(refused(ModelName.class, OTHER));
    }

    @Test
    void theBareEmbeddingModelIsRefused() {
        assertTrue(refused(PrimaryEmbedding.class, OTHER));
    }

    @Test
    void aDeclaredBeanMayTakeTheBareModel() {
        assertFalse(refused(ModelName.class, DECLARED));
    }

    @Test
    void aTierIsLeftAlone() {
        assertFalse(refused(ModelTier.class, OTHER));
    }

    private static boolean refused(Class<?> qualifier, String bean) {
        return ClientProcessor.refusesModel(List.of(DotName.createSimple(qualifier)), bean, ALLOWED);
    }
}
