package dev.omatheusmesmo.qlawkus.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.approval.RecalledOutsideTurnTest;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** The entry point of messaging and scheduled tasks remembers by itself, as the console does. */
@QuarkusTest
@TestProfile(RecalledOutsideTurnTest.OnlyTheTurnCallsTheModel.class)
@ConnectWireMock
class MessagingRecallTest {

    private static final String FACT = "The dentist is in room 34";

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    FactStore facts;

    @Inject
    WorkingMemoryStore messages;

    @InjectMock
    EmbeddingModel embeddings;

    @BeforeEach
    void aModelThatAnswersAndOneFact() {
        wiremock.resetMappings();
        wiremock.resetScenarios();
        wiremock.resetRequests();
        wiremock.register(post(urlEqualTo("/api/chat")).willReturn(okJson("""
                {"model":"gemma4:e2b","created_at":"2026-11-19T00:00:00Z","message":{"role":"assistant","content":"Room 34."},\
                "done":true,"done_reason":"stop","prompt_eval_count":5,"eval_count":3}""")));
        when(embeddings.embed(anyString())).thenReturn(Response.from(Embedding.from(new float[] { 1, 0 })));
        facts.purgeAll();
        facts.store(FACT, Map.of("source", "remember-tool"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "where is my dentist?",
            "A task the owner asked you to schedule is due now (every day): say where the dentist is" })
    void whatTheOwnerAsksBringsTheFactAndOnlyTheQuestionIsStored(String asked) {
        String conversation = "recall-" + UUID.randomUUID();

        assertEquals("Room 34.", runner.chat(conversation, asked));

        assertTrue(sent().contains(FACT));
        assertTrue(sent().contains("createOrUpdateSkill"), "a skill can be saved from a chat too");
        List<String> stored = messages.getMessages(conversation).stream().filter(UserMessage.class::isInstance)
                .map(message -> ((UserMessage) message).singleText()).toList();
        assertEquals(List.of(asked), stored);

        runner.chat(conversation, "thanks");
        assertEquals(List.of(FactChunker.factId(FACT)),
                RecalledFacts.of((UserMessage) messages.getMessages(conversation).stream()
                        .filter(UserMessage.class::isInstance).findFirst().orElseThrow()));
        assertFalse(sent().contains(FactChunker.factId(FACT)), "the id is for the owner and costs no tokens");
    }

    @Test
    void everyTurnIsStoredWithItsOwnIdWithOrWithoutAFact() {
        String conversation = "recall-" + UUID.randomUUID();

        runner.chat(conversation, "where is my dentist?");
        facts.purgeAll();
        runner.chat(conversation, "thanks");

        List<String> turns = messages.getMessages(conversation).stream().filter(UserMessage.class::isInstance)
                .map(message -> TurnId.of((UserMessage) message).orElseThrow()).toList();
        assertEquals(2, turns.stream().filter(TurnId::isValid).distinct().count());
        assertFalse(sent().contains(turns.getFirst()), "the id is for the owner and costs no tokens");
    }

    @Test
    void aCrewWorkerIsShownNoFactItsTaskDidNotShare() {
        runner.chat(ConversationId.CREW_PREFIX + UUID.randomUUID(), "find the room of the dentist");

        assertFalse(sent().contains(FACT));
    }

    @Test
    void aTextOfTheProgramLooksNothingUp() {
        runner.chat(ConversationId.HEARTBEAT, "Go through the checklist");
        runner.chat("recall-" + UUID.randomUUID(), ProgramMessage.APPROVAL_DECISION.opening() + "1234: approved");

        assertFalse(sent().contains(FACT));
        verify(embeddings, never()).embed("Go through the checklist");
    }

    private String sent() {
        List<String> bodies = wiremock.find(postRequestedFor(urlEqualTo("/api/chat"))
                .withRequestBody(matchingJsonPath("$.tools[0]"))).stream().map(request -> request.getBodyAsString()).toList();
        assertFalse(bodies.isEmpty());
        return String.join("\n", bodies);
    }
}
