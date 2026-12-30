package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.ChatCompletedEvent;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGate;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/** The path from a finished turn to a skill in the database, with a mocked model and no skill like the new one. */
@QuarkusTest
class SkillExtractorObserverTest {

    private static final String DEPLOY_STEPS = """
            1. Build the site with the site profile and check that no link is broken.
            2. Push the generated folder to the pages branch.
            3. Open the published address and compare the version in the footer with the one you built.""";

    @InjectMock
    ChatModel chatModel;

    @Inject
    SkillStore skillStore;

    @InjectMock
    TurnGate turnGate;

    @InjectMock
    SkillSimilarity similarity;

    @Inject
    Event<ChatCompletedEvent> chatCompleted;

    @AfterEach
    void cleanup() {
        skillStore.delete("deploy-static-site");
    }

    @Test
    void onChatCompleted_gateSaysNo_modelIsNeverCalled() throws Exception {
        fireChatCompleted(new UserMessage("How do I deploy the site?"), AiMessage.from(DEPLOY_STEPS));

        verify(turnGate).worthIt(argThat(q -> "reusable-procedure".equals(q.id())), anyList());
        verify(chatModel, never()).chat(anyString());
    }

    @Test
    void onChatCompleted_gateSaysYes_distillationRunsAsBefore() throws Exception {
        when(turnGate.worthIt(argThat(q -> "reusable-procedure".equals(q.id())), anyList())).thenReturn(true);
        when(chatModel.chat(anyString())).thenReturn("NONE");

        fireChatCompleted(new UserMessage("How do I deploy the site?"), AiMessage.from(DEPLOY_STEPS));

        verify(chatModel).chat(anyString());
    }

    private void fireChatCompleted(ChatMessage... messages) throws Exception {
        chatCompleted.fireAsync(new ChatCompletedEvent(List.of(messages)))
                .toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    @Test
    void onChatCompleted_aProcedureIsProposedAndTheNextTurnImprovesIt() throws Exception {
        when(turnGate.worthIt(any(), anyList())).thenReturn(true);
        when(chatModel.chat(anyString())).thenReturn("""
                NEW: deploy-static-site
                WHY: Every release ends with it.
                DESCRIPTION: Deploy the static site
                ---
                1. Build with mvn
                2. Push to the pages branch""");

        fireChatCompleted(new UserMessage("How do I deploy the site?"), AiMessage.from(DEPLOY_STEPS));

        assertEquals("1. Build with mvn\n2. Push to the pages branch",
                skillStore.get("deploy-static-site").orElseThrow().body());
        assertTrue(skillStore.index().stream().noneMatch(skill -> skill.name().equals("deploy-static-site")));

        when(chatModel.chat(contains("- deploy-static-site: Deploy the static site"))).thenReturn("UPDATE: deploy-static-site");
        when(chatModel.chat(contains("An agent follows this skill"))).thenReturn("""
                DESCRIPTION: Deploy the static site
                ---
                1. Build with mvn
                2. Push to the pages branch
                3. Compare the version in the footer""");

        fireChatCompleted(new UserMessage("How do I deploy the site?"), AiMessage.from(DEPLOY_STEPS));

        assertTrue(skillStore.get("deploy-static-site").orElseThrow().body().endsWith("3. Compare the version in the footer"));
    }
}
