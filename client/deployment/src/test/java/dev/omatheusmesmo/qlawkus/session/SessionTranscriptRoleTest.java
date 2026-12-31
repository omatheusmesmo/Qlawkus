package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.dto.SessionMessage;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes.Author;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes.Note;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

class SessionTranscriptRoleTest {

    @Test
    void whatAnotherSessionWroteIsNotShownAsWordsOfTheOwner() {
        String prompt = SessionMessages.prompt(List.of(new Note(Author.SESSION, "From \"Code\": It is done.")));
        WorkingMemoryStore store = mock(WorkingMemoryStore.class);
        when(store.getMessages("task-review")).thenReturn(List.of(UserMessage.from("Wait for the other session."),
                AiMessage.from("Waiting."), UserMessage.from(prompt), AiMessage.from("It is done.")));
        SecretRedactor redactor = mock(SecretRedactor.class);
        when(redactor.redact(anyString())).thenAnswer(call -> call.getArgument(0));
        SessionTranscript transcript = new SessionTranscript(store, redactor, mock(FeedbackStore.class), 2_000);

        List<SessionMessage> shown = transcript.page("task-review", null, null).messages();

        assertEquals(List.of(new SessionMessage("user", "Wait for the other session."),
                new SessionMessage("assistant", "Waiting."),
                new SessionMessage("session", "- From \"Code\": It is done."),
                new SessionMessage("assistant", "It is done.")), shown);
    }
}
