package dev.omatheusmesmo.qlawkus.tool.reread;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.TurnContextChatMemory;
import dev.omatheusmesmo.qlawkus.model.ContextBudget;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;

/** What counts as "the model still sees the text", on contexts shaped the way each memory shapes them. */
class RereadGuardContextRulesTest {

    private static final String CONVERSATION = "owner";
    private static final String PATH = "src/App.java";
    private static final String TEXT = "{\"content\":\"" + "class App {} ".repeat(200) + "\"}";
    private static final String LONG = "class App {} ".repeat(3000);

    private final RereadGuard guard = new RereadGuard(true);

    @Test
    void aPrunedResultDoesNotCountAlthoughItKeepsTheAttributesOfTheOriginal() {
        ToolExecutionResultMessage read = message(answer());
        ToolExecutionResultMessage pruned = CompactionMessages.replaceToolResult(read,
                "[Output of readFile pruned. Preview: " + TEXT.substring(0, 200) + "...]",
                CompactionMessages.KIND_PRUNED);
        assertEquals(read.attributes().get(RereadGuard.READ_HASH), pruned.attributes().get(RereadGuard.READ_HASH));

        guard.outgoing(CONVERSATION, List.of(read));
        assertTrue(isPointer(answer()));

        guard.outgoing(CONVERSATION, List.of(pruned));
        assertEquals(TEXT, answer().resultText());
    }

    @Test
    void ofTheMessagesCompactionDerivesOnlyACollapsedOneThatHoldsTheTextCounts() {
        ToolExecutionResultMessage read = message(answer());

        for (String kind : List.of(CompactionMessages.KIND_TRUNCATED, CompactionMessages.KIND_PRUNED)) {
            sendInContext(CompactionMessages.replaceToolResult(read, TEXT, kind));
            assertEquals(TEXT, answer().resultText(), kind);
        }
        sendInContext(CompactionMessages.replaceToolResult(read, "[Repeated] " + TEXT,
                CompactionMessages.KIND_COLLAPSED));
        assertEquals(TEXT, answer().resultText());

        sendInContext(CompactionMessages.replaceToolResult(read, TEXT + "\n[repeated twice]",
                CompactionMessages.KIND_COLLAPSED));
        assertTrue(isPointer(answer()));
    }

    @Test
    void aResultAnotherExecutorRewroteDoesNotCount() {
        ToolExecutionResult read = answer();

        sendInContext(message(ToolExecutionResult.builder().resultText(TEXT.replace("class", "[redacted]"))
                .attributes(read.attributes()).build()));

        assertEquals(TEXT, answer().resultText());
    }

    @Test
    void aReadTheMessageWindowEvictedIsReturnedWholeAndItsPointerIsReplaced() {
        RereadGuardChatMemory memory = new RereadGuardChatMemory(
                MessageWindowChatMemory.builder().id(CONVERSATION).maxMessages(4).build(), guard);
        exchange(memory, answer());
        ToolExecutionResult pointer = answer();
        assertTrue(isPointer(pointer));
        exchange(memory, pointer);
        assertTrue(isPointer(answer()));

        exchange(memory, ToolExecutionResult.builder().resultText("another tool").build());

        String context = ScriptedReads.texts(memory.messages());
        assertFalse(context.contains(ScriptedReads.POINTER), context);
        assertTrue(context.contains(ScriptedReads.GONE), context);
        assertEquals(TEXT, answer().resultText());
    }

    @Test
    void replacingAPointerKeepsWhatAnotherExecutorAddedAroundIt() {
        sendInContext(message(answer()));
        ToolExecutionResult pointer = answer();
        ToolExecutionResultMessage framed = message(ToolExecutionResult.builder()
                .resultText("<tool-result>\n" + pointer.resultText() + "\n</tool-result>\n\n<owner-note>stop</owner-note>")
                .attributes(pointer.attributes()).build());

        String sent = ScriptedReads.texts(guard.outgoing(CONVERSATION, List.of(framed)));

        assertFalse(sent.contains(ScriptedReads.POINTER), sent);
        assertTrue(sent.contains(ScriptedReads.GONE), sent);
        assertTrue(sent.endsWith("<owner-note>stop</owner-note>"), sent);
    }

    /** How each loop asks for the messages of its next request. */
    enum Loop {
        SYNC(memory -> memory.view(memory.history())),
        STREAMED(TurnContextChatMemory::messages);

        final Function<TurnContextChatMemory, List<ChatMessage>> request;

        Loop(Function<TurnContextChatMemory, List<ChatMessage>> request) {
            this.request = request;
        }
    }

    @ParameterizedTest
    @EnumSource(Loop.class)
    void aReadThatIsTheLastMessageCountsAlthoughTheTurnContextIsAppendedToWhatIsSent(Loop loop) {
        TurnContextChatMemory memory = routed();
        append(memory, answer());
        String sent = lastText(loop.request.apply(memory));
        assertTrue(sent.startsWith(TEXT) && sent.contains(TurnContextChatMemory.OPEN), sent);

        ToolExecutionResult repeated = answer();

        assertTrue(isPointer(repeated), repeated.resultText());
        append(memory, repeated);
        List<ChatMessage> next = loop.request.apply(memory);
        assertEquals(TEXT, ((ToolExecutionResultMessage) next.get(1)).text());
        assertTrue(lastText(next).startsWith(repeated.resultText()), lastText(next));
        assertTrue(lastText(next).contains(TurnContextChatMemory.OPEN), lastText(next));
    }

    @ParameterizedTest
    @EnumSource(Loop.class)
    void aPointerThatIsTheLastMessageIsReplacedWhenItsTextIsGone(Loop loop) {
        TurnContextChatMemory memory = routed();
        append(memory, answer());
        loop.request.apply(memory);
        ToolExecutionResult pointer = answer();
        memory.setHistory(List.of());
        append(memory, pointer);

        String sent = lastText(loop.request.apply(memory));

        assertFalse(sent.contains(ScriptedReads.POINTER), sent);
        assertTrue(sent.contains(ScriptedReads.GONE) && sent.contains(TurnContextChatMemory.OPEN), sent);
        assertEquals(TEXT, answer().resultText());
    }

    @Test
    void whatWasSentOnceIsSentTheSameAsLongAsTheContextOnlyGrows() {
        ChatMessage read = message(answer());
        sendInContext(read);
        ChatMessage pointer = message(answer());
        List<ChatMessage> compacted = List.of(pointer, UserMessage.from("go on"), read, pointer, read);
        List<ChatMessage> whole = guard.outgoing(CONVERSATION, compacted);

        assertTrue(((ToolExecutionResultMessage) whole.getFirst()).text().contains(ScriptedReads.GONE));
        assertEquals(compacted.subList(1, compacted.size()), whole.subList(1, whole.size()));
        for (int size = 1; size < compacted.size(); size++) {
            assertEquals(whole.subList(0, size), guard.outgoing(CONVERSATION, compacted.subList(0, size)));
        }
    }

    @Test
    void aPointerIsReplacedWhenTheTextItNamesIsCutToFitTheModelsWindow() {
        ToolExecutionResultMessage read = message(answer(LONG));
        sendInContext(read);
        ToolExecutionResultMessage pointer = message(answer(LONG));
        assertTrue(pointer.text().contains(ScriptedReads.POINTER));
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from("You are the agent."), read, pointer).build();

        assertEquals(request, ContextBudget.fit(request, ServedTier.FALLBACK, 32768));
        ChatRequest cut = ContextBudget.fit(request, ServedTier.FALLBACK, 8192);

        String sent = ScriptedReads.texts(cut.messages());
        assertFalse(sent.contains(ScriptedReads.POINTER), sent);
        assertTrue(sent.contains(ScriptedReads.GONE) && sent.contains("force=true"), sent);
        assertTrue(ContextBudget.estimate(cut) <= ContextBudget.usable(cut, 8192));
    }

    @Test
    void theNoteIsNoLongerThanThePointerSoAFittedRequestStillFits() {
        sendInContext(message(answer()));
        ToolExecutionResultMessage pointer = message(answer());

        ToolExecutionResultMessage note = (ToolExecutionResultMessage) guard.outgoing(CONVERSATION, List.of(pointer))
                .getFirst();

        assertTrue(note.text().length() <= pointer.text().length(), note.text());
    }

    private TurnContextChatMemory routed() {
        return new TurnContextChatMemory(new RereadGuardChatMemory(
                MessageWindowChatMemory.builder().id(CONVERSATION).maxMessages(20).build(), guard),
                new TaskLedgers(TaskLedgers.Settings.defaults(), TestRedactors.withNoConfiguredSecrets()),
                () -> "Right now it is 10:00.");
    }

    private static void append(TurnContextChatMemory memory, ToolExecutionResult result) {
        ToolExecutionResultMessage message = message(result);
        memory.add(AiMessage.from(ToolExecutionRequest.builder().id(message.id()).name("readFile").build()));
        memory.add(message);
    }

    private static String lastText(List<ChatMessage> messages) {
        return ((ToolExecutionResultMessage) messages.getLast()).text();
    }

    private ToolExecutionResult answer() {
        return answer(TEXT);
    }

    private ToolExecutionResult answer(String text) {
        return guard.answer(CONVERSATION, PATH, false, ToolExecutionResult.builder().resultText(text).build());
    }

    private void sendInContext(ChatMessage message) {
        guard.outgoing(CONVERSATION, List.of(message));
    }

    private static void exchange(RereadGuardChatMemory memory, ToolExecutionResult result) {
        ToolExecutionResultMessage message = message(result);
        memory.add(AiMessage.from(ToolExecutionRequest.builder().id(message.id()).name("readFile").build()));
        memory.add(message);
        memory.messages();
    }

    private static ToolExecutionResultMessage message(ToolExecutionResult result) {
        return ToolExecutionResultMessage.builder().id(UUID.randomUUID().toString()).toolName("readFile")
                .text(result.resultText()).attributes(result.attributes()).build();
    }

    private static boolean isPointer(ToolExecutionResult result) {
        return result.resultText().contains(ScriptedReads.POINTER);
    }
}
