package dev.omatheusmesmo.qlawkus.it.markdown;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.junit.QuarkusIntegrationTest;

/**
 * The same in the packaged application, where the Markdown parser needs a resource that a native image could lack. No
 * embedding model answers there, and a fact is saved all the same.
 */
@QuarkusIntegrationTest
@QuarkusTestResource(value = ForeignMemoryIT.EmptyAgent.class, restrictToAnnotatedClass = true)
class ForeignMemoryIT extends ForeignMemoryTest {

    public static class EmptyAgent implements QuarkusTestResourceLifecycleManager {

        @Override
        public Map<String, String> start() {
            try {
                Path root = Files.createTempDirectory(Path.of("target").toAbsolutePath(), "foreign-memory");
                return Map.of("qlawkus.agent.facts.root", root.resolve("facts").toString(),
                        "qlawkus.agent.state.root", root.resolve("state").toString(),
                        "qlawkus.agent.episodic.root", root.resolve("journals").toString(),
                        "qlawkus.agent.working-memory.root", root.resolve("working-memory").toString(),
                        "qlawkus.skills.roots", root.resolve("skills").toString(),
                        "qlawkus.startup-thought.enabled", "false",
                        "qlawkus.embedding.base-url", "http://localhost:1/v1",
                        "qlawkus.model.retry-initial-delay", "10ms",
                        "qlawkus.model.retry-max-delay", "20ms");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void stop() {
        }
    }
}
