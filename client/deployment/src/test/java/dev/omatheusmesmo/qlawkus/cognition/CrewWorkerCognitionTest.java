package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;

/**
 * The cognition tools are not {@code @QlawTool} beans, so the approval gate never sees them. Inside a
 * crew worker conversation they have to refuse on their own, and what the worker says is never archived.
 */
class CrewWorkerCognitionTest {

    private static final String WORKER = "qlawkus-crew-0123456789abcdef-research";

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();

    @BeforeEach
    void insideAWorker() {
        delivery.set(WORKER, "discord", "chat");
    }

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void aWorkerCannotStoreAFact() {
        RememberFactTool tool = new RememberFactTool();
        tool.factStore = mock(FactStore.class);
        tool.delivery = delivery;

        assertTrue(tool.rememberFact("User likes tea", null).startsWith("Not run"));
        verifyNoInteractions(tool.factStore);
    }

    @Test
    void aWorkerCannotRewriteTheOwnerProfile() {
        UpdateUserProfileTool tool = new UpdateUserProfileTool();
        tool.userProfileStore = mock(UserProfileStore.class);
        tool.delivery = delivery;

        assertTrue(tool.updateUserProfile("worker view").startsWith("Not run"));
        assertTrue(tool.updateOwnerName("Mallory").startsWith("Not run"));
        verifyNoInteractions(tool.userProfileStore);
    }

    @Test
    void aWorkerCannotChangeThePersona() {
        UpdateSelfStateTool tool = new UpdateSelfStateTool();
        tool.soulStore = mock(SoulStore.class);
        tool.delivery = delivery;

        assertTrue(tool.updateCurrentState("busy").startsWith("Not run"));
        assertTrue(tool.updateMood("PLAYFUL").startsWith("Not run"));
        assertTrue(tool.updateCoreIdentity("someone else").startsWith("Not run"));
        assertTrue(tool.updateName("Other").startsWith("Not run"));
        verifyNoInteractions(tool.soulStore);
    }

    @Test
    void aWorkerCannotWriteOrDeleteASkill() {
        InMemorySkillStore store = new InMemorySkillStore();
        ManageSkillTool tool = new ManageSkillTool(store, delivery);

        assertTrue(tool.createOrUpdateSkill("from-worker", "d", "b").startsWith("Not run"));
        assertTrue(tool.deleteSkill("from-worker").startsWith("Not run"));
        assertTrue(store.get("from-worker").isEmpty());
    }

    @Test
    void aWorkerCannotSearchFactsUnlessTheyWereShared() {
        SearchMemoriesTool tool = new SearchMemoriesTool();
        tool.factStore = mock(FactStore.class);
        tool.agentConfig = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        tool.delivery = delivery;
        tool.memoryPolicy = new DefaultWorkerMemoryPolicy();

        List<String> found = tool.searchMemories("where the owner works");

        assertEquals(1, found.size());
        assertTrue(found.get(0).startsWith("Not run"), found.get(0));
        verifyNoInteractions(tool.factStore);
    }

    @Test
    void aWorkerCannotSearchTranscriptsUnlessTheyWereShared() {
        SearchTranscriptsTool tool = new SearchTranscriptsTool();
        tool.factStore = mock(FactStore.class);
        tool.agentConfig = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        tool.delivery = delivery;
        tool.memoryPolicy = (memoryId, slice) -> slice == MemorySlice.FACTS;

        List<String> found = tool.searchTranscripts("what we said about the release");

        assertEquals(1, found.size());
        assertTrue(found.get(0).startsWith("Not run"), found.get(0));
        verifyNoInteractions(tool.factStore);
    }

    @Test
    void aWorkerSearchesTheFactsTheOrchestratorShared() {
        SearchMemoriesTool tool = new SearchMemoriesTool();
        tool.factStore = mock(FactStore.class);
        tool.agentConfig = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        tool.delivery = delivery;
        tool.memoryPolicy = (memoryId, slice) -> slice == MemorySlice.FACTS;
        when(tool.factStore.search(eq("employer"), anyInt(), anyDouble())).thenReturn(List.of("Owner works at Acme"));

        assertEquals(List.of("Owner works at Acme"), tool.searchMemories("employer"));
    }

    @Test
    void onlyACrewWorkerIsEverNarrowedWhateverThePolicySays() {
        delivery.set("telegram:42", "telegram", "42");
        SearchMemoriesTool tool = new SearchMemoriesTool();
        tool.factStore = mock(FactStore.class);
        tool.agentConfig = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        tool.delivery = delivery;
        tool.memoryPolicy = (memoryId, slice) -> false;
        when(tool.factStore.search(eq("employer"), anyInt(), anyDouble())).thenReturn(List.of("Owner works at Acme"));

        assertEquals(List.of("Owner works at Acme"), tool.searchMemories("employer"));
    }

    @Test
    void workerMessagesAreNotArchivedAsTranscripts() {
        TranscriptArchiveObserver observer = new TranscriptArchiveObserver();
        observer.factStore = mock(FactStore.class);
        observer.agentConfig = mock(AgentConfig.class);
        AgentConfig.TranscriptArchive archive = () -> true;
        when(observer.agentConfig.transcriptArchive()).thenReturn(archive);

        observer.onMessagesAppended(new MessagesAppendedEvent(WORKER,
                List.of(UserMessage.from("brief"), AiMessage.from("result"))));

        verify(observer.factStore, never()).store(any(), any());
    }
}
