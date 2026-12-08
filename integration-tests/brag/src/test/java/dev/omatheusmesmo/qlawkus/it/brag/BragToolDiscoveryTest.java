package dev.omatheusmesmo.qlawkus.it.brag;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.util.AnnotationLiteral;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class BragToolDiscoveryTest {

    @Inject
    QlawToolProvider clawToolProvider;

    @Test
    void bragTool_isDiscoveredAsQlawToolBean() {
        Instance<Object> clawToolBeans = Arc.container().select(Object.class, new QlawToolLiteral());
        Set<String> toolClassNames = clawToolBeans.stream()
                .map(proxy -> ClientProxy.unwrap(proxy).getClass().getName())
                .collect(Collectors.toSet());

        assertTrue(toolClassNames.stream().anyMatch(n -> n.startsWith("dev.omatheusmesmo.qlawkus.tools.brag.BragTool")),
                "BragTool should be discovered via @QlawTool. Got: " + toolClassNames);
    }

    @Test
    void clawToolProvider_providesAllBragToolSpecs() {
        ToolProviderResult result = clawToolProvider.provideTools(null);
        assertNotNull(result, "QlawToolProvider should return a non-null result");
        assertFalse(result.tools().isEmpty(), "QlawToolProvider should provide tool specs");

        Set<String> toolNames = result.tools().keySet().stream()
                .map(ToolSpecification::name)
                .collect(Collectors.toSet());

        assertTrue(toolNames.contains("addAchievement"),
                "Should provide addAchievement tool. Got: " + toolNames);
        assertTrue(toolNames.contains("generateMarkdownReport"),
                "Should provide generateMarkdownReport tool. Got: " + toolNames);
        assertTrue(toolNames.contains("deleteAchievement"),
                "Should provide deleteAchievement tool. Got: " + toolNames);
    }

    @SuppressWarnings("serial")
    static class QlawToolLiteral extends AnnotationLiteral<QlawTool> implements QlawTool {
        @Override
        public boolean capturePayload() {
            return true;
        }
    }
}
