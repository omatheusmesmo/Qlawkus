package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;

class SideQuestionTest {

    private final ChatModel model = mock(ChatModel.class);
    private final SideQuestion side = new SideQuestion(model, conversation -> "You are the persona.");

    @Test
    void theQuestionIsWhatFollowsTheCommand() {
        assertEquals(Optional.of("what is 2+2?"), SideQuestion.questionOf("/btw what is 2+2?"));
        assertEquals(Optional.of("what is 2+2?"), SideQuestion.questionOf("  /BTW   what is 2+2?  "));
        assertEquals(Optional.of("what is 2+2?"), SideQuestion.questionOf("/btw@example_bot what is 2+2?"));
        assertEquals(Optional.of("line one\nline two"), SideQuestion.questionOf("/btw line one\nline two"));
    }

    @Test
    void aBareCommandOrAnotherCommandIsNotASideQuestion() {
        assertTrue(SideQuestion.questionOf("/btw").isEmpty(), "a bare /btw is the live status command");
        assertTrue(SideQuestion.questionOf("/btw   ").isEmpty());
        assertTrue(SideQuestion.questionOf("/btwx hello").isEmpty());
        assertTrue(SideQuestion.questionOf("btw what is 2+2?").isEmpty());
        assertTrue(SideQuestion.questionOf("/status").isEmpty());
        assertTrue(SideQuestion.questionOf(null).isEmpty());
        assertFalse(SideQuestion.claims("/btw"));
        assertTrue(SideQuestion.claims("/btw hello"));
    }

    @Test
    void theModelSeesOnlyThePersonaAndTheQuestion() {
        when(model.chat(anyList())).thenReturn(answer("Four."));

        String reply = side.reply("conversation-1", "/btw what is 2+2?");

        assertEquals("Four.", reply);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ChatMessage>> sent = ArgumentCaptor.forClass(List.class);
        verify(model).chat(sent.capture());
        verifyNoMoreInteractions(model);
        List<ChatMessage> messages = sent.getValue();
        assertEquals(2, messages.size(), "no conversation history and no earlier turn is sent: " + messages);
        assertTrue(((SystemMessage) messages.get(0)).text().startsWith("You are the persona."));
        assertTrue(((SystemMessage) messages.get(0)).text().contains("side question"));
        assertEquals("what is 2+2?", ((UserMessage) messages.get(1)).singleText());
    }

    @Test
    void aFailingModelGivesAFixedReplyThatNamesNoError() {
        when(model.chat(anyList())).thenThrow(new IllegalStateException("provider said key sk-secret is bad"));

        String reply = side.reply("conversation-1", "/btw what is 2+2?");

        assertEquals(SideQuestion.FAILURE_REPLY, reply);
        assertFalse(reply.contains("sk-secret"));
    }

    @Test
    void anEmptyAnswerGivesTheFixedReply() {
        when(model.chat(anyList())).thenReturn(answer("  "));

        assertEquals(SideQuestion.FAILURE_REPLY, side.reply("conversation-1", "/btw hello"));
    }

    private static ChatResponse answer(String text) {
        return ChatResponse.builder().aiMessage(AiMessage.from(text)).build();
    }
}
