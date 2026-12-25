package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownWorkingMemoryFiles;
import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(HybridActiveMemoryTest.HybridBackend.class)
class HybridMemoryPurgeTest {

    @Inject
    WorkingMemoryStore memory;
    @Inject
    MemoryAdminService admin;
    @Inject
    CognitionReconciler reconciler;
    @Inject
    AgentConfig config;

    @Test
    void aFullPurgeClearsBothImportedAndExportedConversations() {
        var files = new MarkdownWorkingMemoryFiles(Path.of(config.workingMemory().root()));
        String imported = "import-" + UUID.randomUUID();
        String exported = "export-" + UUID.randomUUID();
        files.append(imported, List.of(ChatMessageJson.serialize(UserMessage.from("Earlier meeting"))));
        memory.appendMessages(exported, List.of(UserMessage.from("Later meeting")), false);
        reconciler.reconcileAll();
        assertEquals(1, memory.getMessages(imported).size());
        assertTrue(files.exists(exported));

        admin.purgeAllMemory();
        assertTrue(memory.getMessages(exported).isEmpty());
        reconciler.reconcileAll();

        assertTrue(memory.getMessages(exported).isEmpty());
        assertTrue(memory.getMessages(imported).isEmpty());
        assertTrue(files.listMemoryIds().isEmpty());
    }
}
