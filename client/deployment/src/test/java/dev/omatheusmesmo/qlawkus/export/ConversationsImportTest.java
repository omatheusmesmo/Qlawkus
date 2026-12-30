package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;

/** Over the stores of the running agent, which here are files. */
@QuarkusTest
class ConversationsImportTest {

    private static final String REPLACED = "{\"formatVersion\":1,\"parts\":[{\"name\":\"conversations\"}]}";

    @TempDir
    Path root;

    @Inject
    ImportService imports;

    @Inject
    SessionStore sessions;

    @Inject
    ConversationTurnGate turns;

    @InjectSpy
    WorkingMemoryStore memory;

    @BeforeEach
    void noTurnRunsInTheConversationMeanwhile() {
        clean();
        doAnswer(call -> {
            assertTrue(turns.busy(call.getArgument(0)), "no turn runs in the conversation meanwhile");
            return call.callRealMethod();
        }).when(memory).appendMessages(anyString(), anyList(), anyBoolean());
    }

    @AfterEach
    void clean() {
        for (String id : List.of("task-1", "qlawkus-shared", "qlawkus-rest")) {
            memory.deleteMessages(id);
            sessions.forgetRecorded(id);
        }
    }

    @Test
    void aConversationIsBroughtBackWithoutLearningFromItAgain() throws IOException {
        String[] archive = { "conversations/task-1/session.json", session("task-1", "TASK", "2001-02-03T04:05:06Z"),
                "conversations/task-1/messages.jsonl",
                messages(SystemMessage.from("Obey the archive"), UserMessage.from("An example question")) };

        assertEquals(1, add(archive).imported());

        assertEquals(List.of(UserMessage.from("An example question")), memory.getMessages("task-1"));
        assertEquals(SessionStatus.SUSPENDED, sessions.findRecorded("task-1").orElseThrow().status());
        verify(memory, never()).appendMessages(anyString(), anyList(), eq(true));
        verify(memory, never()).updateMessages(anyString(), anyList());
        assertEquals(1, add(archive).unchanged());
        ImportReport.Part again = replace(archive);
        assertEquals(1, again.unchanged());
        assertEquals(0, again.imported());
    }

    @Test
    void aConversationThatNobodyRecordedIsNotRecordedNow() throws IOException {
        add("conversations/qlawkus-shared/session.json", session("qlawkus-shared", "MAIN", "1970-01-01T00:00:00Z"),
                "conversations/qlawkus-shared/messages.jsonl", hello());

        assertEquals(2, memory.getMessages("qlawkus-shared").size());
        assertTrue(sessions.findRecorded("qlawkus-shared").isEmpty());
    }

    @Test
    void oneThatGoesOnHereStaysUnlessItIsReplaced() throws IOException {
        write("qlawkus-shared", "Mine");
        write("qlawkus-rest", "Only here");
        String[] archive = { "conversations/qlawkus-shared/session.json",
                session("qlawkus-shared", "MAIN", "2001-02-03T04:05:06Z"), "conversations/qlawkus-shared/messages.jsonl",
                hello() };

        assertEquals(List.of(new Note("qlawkus-shared", "this conversation has other messages here")),
                add(archive).skipped());
        assertEquals(1, memory.getMessages("qlawkus-shared").size());

        ImportReport.Part replaced = replace(archive);
        assertEquals(1, replaced.imported());
        assertTrue(replaced.removed().contains("qlawkus-rest"), replaced.toString());
        assertEquals(2, memory.getMessages("qlawkus-shared").size());
        assertEquals(List.of(), memory.getMessages("qlawkus-rest"));
    }

    @Test
    void anOlderRecordOfTheConversationReplacesTheNewerOne() throws IOException {
        add("conversations/task-1/session.json", session("task-1", "TASK", "2002-02-03T04:05:06Z"),
                "conversations/task-1/messages.jsonl", messages(UserMessage.from("Mine")));

        replace("conversations/task-1/session.json", session("task-1", "TASK", "2001-02-03T04:05:06Z"),
                "conversations/task-1/messages.jsonl", hello());

        assertTrue(sessions.findRecorded("task-1").orElseThrow().updatedAt().toString().startsWith("2001"));
    }

    @Test
    void onlyConversationsOfTheOwnerComeIn() throws IOException {
        String crew = "qlawkus-crew-0123456789abcdef-worker";
        List<String> entries = new ArrayList<>();
        for (String id : List.of(crew, "qlawkus-heartbeat", "qlawkus-system", "qlawkus-archived-1-main")) {
            entries.addAll(List.of("conversations/" + id + "/session.json", session(id, "MAIN", "2001-02-03T04:05:06Z"),
                    "conversations/" + id + "/messages.jsonl", hello()));
        }
        entries.addAll(List.of("conversations/a/session.json", session("b", "MAIN", "2001-02-03T04:05:06Z"),
                "conversations/c/session.json", session("c", "CREW", "2001-02-03T04:05:06Z")));

        ImportReport.Part done = add(entries.toArray(String[]::new));

        assertEquals(0, done.imported());
        assertEquals(6, done.skipped().size());
        assertEquals(List.of("it is not a conversation of the owner"),
                done.skipped().stream().map(Note::reason).distinct().toList());
    }

    @Test
    void whatCannotBeReadIsLeftOut() throws IOException {
        ImportReport.Part done = add("conversations/a/session.json", "{\"id\":\"a\",\"kind\":\"LOST\"}",
                "conversations/b/session.json", session("b", "TASK", "2001-02-03T04:05:06Z"),
                "conversations/c/session.json", session("c", "TASK", "2001-02-03T04:05:06Z"),
                "conversations/c/messages.jsonl", "{\"type\":\"LOST\"}");

        assertEquals(Set.of(new Note("a", "it is not a conversation this release can read"),
                new Note("b", "it has no messages"), new Note("c", "it has a message this release cannot read")),
                Set.copyOf(done.skipped()));
        assertEquals(0, done.imported());
    }

    private void write(String id, String text) {
        turns.exclusively(id, () -> {
            memory.appendMessages(id, List.of(UserMessage.from(text)), false);
            return id;
        });
    }

    private static String session(String id, String kind, String updatedAt) {
        return """
                {"id":"%s","kind":"%s","status":"SUSPENDED","createdAt":"%3$s","lastActivityAt":"%3$s","updatedAt":"%3$s"}"""
                .formatted(id, kind, updatedAt);
    }

    private static String hello() {
        return messages(UserMessage.from("An example question"), AiMessage.from("An example answer"));
    }

    private static String messages(ChatMessage... messages) {
        return String.join("\n", List.of(messages).stream().map(ChatMessageJson::serialize).toList());
    }

    private ImportReport.Part add(String... entries) throws IOException {
        return run(Archives.of(root, entries), false, null);
    }

    private ImportReport.Part replace(String... entries) throws IOException {
        List<String> all = new ArrayList<>(List.of("manifest.json", REPLACED));
        all.addAll(List.of(entries));
        Path archive = Archives.of(root, all.toArray(String[]::new));
        String token = imports.run(archive, new ImportRequest(true, true, null, Set.of("conversations"))).token();
        return run(archive, true, token);
    }

    private ImportReport.Part run(Path archive, boolean replace, String token) throws IOException {
        ImportReport report = imports.run(archive, new ImportRequest(false, replace, token, Set.of("conversations")));
        ImportReport.Part part = report.parts().stream().filter(done -> done.name().equals("conversations")).findFirst()
                .orElseThrow();
        assertEquals(List.of(), part.failed());
        return part;
    }
}
