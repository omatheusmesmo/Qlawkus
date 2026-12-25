package dev.omatheusmesmo.qlawkus.tool;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The tool catalog is built again on every turn. A tool bean with no scope of its own would be created again with it,
 * which costs its initialization each time and loses what it keeps between calls, such as the processes the shell runs.
 */
@QuarkusTest
class QlawToolInstancesTest {

    @Inject
    @QlawTool
    Instance<Object> tools;

    @Test
    void everyTurnGetsTheSameToolBeans() {
        List<Object> first = beans();
        List<Object> second = beans();

        assertFalse(first.isEmpty());
        for (int i = 0; i < first.size(); i++) {
            assertSame(first.get(i), second.get(i));
        }
    }

    private List<Object> beans() {
        return tools.stream().map(ClientProxy::unwrap).toList();
    }
}
