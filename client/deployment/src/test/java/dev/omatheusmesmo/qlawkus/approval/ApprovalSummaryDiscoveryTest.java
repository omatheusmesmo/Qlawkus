package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.quarkus.test.junit.QuarkusTest;

/**
 * A tool bean that implements {@link ApprovalSummary} is found through CDI with no registration: the
 * gate asks every summary bean and takes the first one that knows the tool. {@code @QlawTool} is a
 * qualifier, so a tool bean has no {@code @Default}; the gate must look the beans up with {@code @Any}.
 */
@QuarkusTest
class ApprovalSummaryDiscoveryTest {

    @Inject
    @Any
    Instance<ApprovalSummary> summaries;

    @Test
    void theGatedShellToolsAreFoundAsSummaryBeans() throws Exception {
        Optional<ApprovalEffect> effect = summaries.stream()
                .map(summary -> summary.describe("runCommand", new ObjectMapper().createObjectNode()
                        .put("command", "ls")))
                .flatMap(Optional::stream)
                .findFirst();

        assertTrue(effect.isPresent());
        assertEquals("Run \"ls\" in the workspace", effect.get().summary());
    }
}
