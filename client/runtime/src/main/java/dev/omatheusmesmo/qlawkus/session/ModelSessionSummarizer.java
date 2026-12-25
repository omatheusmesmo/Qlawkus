package dev.omatheusmesmo.qlawkus.session;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.model.CompactionSummaryChatModel;
import dev.omatheusmesmo.qlawkus.model.SummaryUnavailableException;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkiverse.langchain4j.ModelName;

/**
 * Summarizes a conversation through the {@code compaction-summary} model, the one compaction already uses: it runs
 * under the batch workload, on the secondary tier, behind the model guard, so a summary never spends the
 * interactive quota.
 *
 * <p>
 * The transcript is scrubbed with {@link SecretRedactor} before it is sent and the answer after it comes back,
 * so a secret the owner pasted never reaches the model through this path nor lands in the stored summary. Only the
 * most recent part of a long transcript is sent, bounded by {@link #MAX_INPUT_CHARS}; the earlier part is already
 * in the previous summary, which is an input too.
 *
 * <p>
 * The length the owner configured is asked for in the prompt and enforced on the answer, while the output cap sent
 * to the provider is higher by {@link #REASONING_ALLOWANCE_TOKENS}: a reasoning model spends the same cap on its
 * reasoning, and with the bare length it can stop before it writes a word.
 */
@ApplicationScoped
public class ModelSessionSummarizer implements SessionSummarizer {

    static final int MAX_INPUT_CHARS = 24_000;

    static final int MAX_MESSAGE_CHARS = 2_000;

    static final int REASONING_ALLOWANCE_TOKENS = 4_096;

    static final int CHARS_PER_TOKEN = 4;

    static final String INSTRUCTIONS = "You write the notes that let a conversation continue after a long pause. "
            + "Summarize it for the assistant that will resume it: the goal, the plan and which step it is on, the "
            + "decisions made and why, the files, names and values that matter, and what is still open. Keep what "
            + "the next step needs, drop pleasantries and tool noise. Write plain text in the language of the "
            + "conversation, never quote credentials, and write at most %d tokens.";

    private final ChatModel model;
    private final SecretRedactor redactor;
    private final AgentConfig config;

    @Inject
    public ModelSessionSummarizer(@ModelName(CompactionSummaryChatModel.MODEL_NAME) ChatModel model,
            SecretRedactor redactor, AgentConfig config) {
        this.model = model;
        this.redactor = redactor;
        this.config = config;
    }

    @Override
    public String summarize(String previous, List<ChatMessage> transcript) {
        int length = config.session().summaryMaxTokens();
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from(INSTRUCTIONS.formatted(length)), UserMessage.from(input(previous, transcript)))
                .parameters(ChatRequestParameters.builder().maxOutputTokens(length + REASONING_ALLOWANCE_TOKENS)
                        .build())
                .build();
        ChatResponse response = model.chat(request);
        String text = response == null || response.aiMessage() == null ? null : response.aiMessage().text();
        if (text == null || text.isBlank()) {
            throw new SummaryUnavailableException("the model returned no text" + stop(response));
        }
        String summary = redactor.redact(text).strip();
        int limit = length * CHARS_PER_TOKEN;
        return summary.length() > limit ? summary.substring(0, limit) : summary;
    }

    private static String stop(ChatResponse response) {
        if (response == null) {
            return "";
        }
        Integer spent = response.tokenUsage() == null ? null : response.tokenUsage().outputTokenCount();
        return " (finish reason " + response.finishReason() + ", " + (spent == null ? "unknown" : spent)
                + " output tokens)";
    }

    private String input(String previous, List<ChatMessage> transcript) {
        StringBuilder input = new StringBuilder();
        if (previous != null && !previous.isBlank()) {
            input.append("Summary written at the last pause:\n").append(redactor.redact(previous)).append("\n\n");
        }
        input.append("Conversation since:\n").append(render(transcript));
        return input.toString();
    }

    private String render(List<ChatMessage> transcript) {
        Deque<String> lines = new ArrayDeque<>();
        int budget = MAX_INPUT_CHARS;
        for (int i = transcript.size() - 1; i >= 0 && budget > 0; i--) {
            String line = line(transcript.get(i));
            if (line != null) {
                lines.addFirst(line);
                budget -= line.length();
            }
        }
        return String.join("\n", lines);
    }

    private String line(ChatMessage message) {
        String role;
        String text;
        switch (message) {
            case UserMessage user -> {
                role = "Owner";
                text = user.hasSingleText() ? user.singleText() : "[attachment]";
            }
            case AiMessage ai -> {
                role = "Assistant";
                text = ai.text();
            }
            case ToolExecutionResultMessage result -> {
                role = "Tool result";
                text = result.text();
            }
            default -> {
                return null;
            }
        }
        if (text == null || text.isBlank()) {
            return null;
        }
        String clipped = text.length() > MAX_MESSAGE_CHARS ? text.substring(0, MAX_MESSAGE_CHARS) + " [cut]" : text;
        return role + ": " + redactor.redact(clipped);
    }
}
