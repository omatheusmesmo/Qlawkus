package dev.omatheusmesmo.qlawkus.tool.reread;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.omatheusmesmo.qlawkus.agent.ledger.TurnContextChatMemory;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(RereadGuardOffTest.Off.class)
class RereadGuardOffTest {

    public static class Off implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.file.read.reread-guard", "false");
        }
    }

    @Inject
    QlawToolProvider tools;

    @Inject
    ChatMemoryProvider memories;

    @Inject
    WorkspaceConfinement workspace;

    @Test
    void everyReadReturnsTheText() throws Exception {
        Path target = workspace.getWorkspacePath().resolve("target");
        Files.createDirectories(target);
        Path file = Files.createTempFile(target, "reread-off-", ".txt");
        try {
            Files.writeString(file, RereadGuardTest.body("alpha", 200));
            String path = workspace.getWorkspacePath().relativize(file).toString();
            ScriptedReads reads = new ScriptedReads(tools, memories, ScriptedReads.newConversation());

            String first = reads.read(path);

            assertTrue(first.contains("alpha row 199"));
            assertEquals(first, reads.read(path));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void theMemoryStillChecksThePointersAConversationStoredBefore() {
        TurnContextChatMemory memory = (TurnContextChatMemory) memories.get(ScriptedReads.newConversation());

        assertInstanceOf(RereadGuardChatMemory.class, memory.delegate());
    }
}
