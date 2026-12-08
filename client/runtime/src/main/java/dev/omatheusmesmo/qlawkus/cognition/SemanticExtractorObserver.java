package dev.omatheusmesmo.qlawkus.cognition;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.quarkus.logging.Log;

@ApplicationScoped
public class SemanticExtractorObserver {

    static final TurnQuestion QUESTION = new TurnQuestion("durable-fact",
            "Does this exchange state a durable fact about the user, such as a preference, a person, a plan or a date, that is worth remembering?");

    static final int MAX_FACTS_PER_EXTRACTION = 10;
    static final int MIN_FACT_LENGTH = 3;
    static final int MAX_FACT_LENGTH = 300;

    private static final String BULLET = "- ";
    private static final String STRUCTURAL_START = "[]{}\"`";

    @Inject
    ChatModel chatModel;

    @Inject
    FactStore factStore;

    @Inject
    AgentConfig agentConfig;

    @Inject
    TurnGates turnGates;

    void onChatCompleted(@ObservesAsync ChatCompletedEvent event) {
        if (!agentConfig.semanticExtractor().enabled())
            return;
        List<ChatMessage> exchange = latestExchange(event.messages());
        if (exchange.isEmpty())
            return;
        if (!turnGates.worthIt(QUESTION, exchange))
            return;

        extractAndStore(exchange);
    }

    public void extractAndStore(Iterable<ChatMessage> messages) {
        try {
            List<ChatMessage> exchange = latestExchange(messages);
            if (exchange.isEmpty())
                return;

            String conversation = ConversationFormatter.format(exchange);

            String extractionPrompt = """
                    Extract factual information and user preferences from this conversation.
                    Return each fact as a separate line prefixed with '- '. If no facts or preferences are present, return nothing.

                    Examples:
                    - User prefers dark theme in IDE
                    - User works with Java and Quarkus
                    - User's name is Matheus
                    - User dislikes var keyword in Java

                    Conversation:
                    %s"""
                    .formatted(conversation);

            String response = WorkloadContext.callAs(WorkloadContext.BATCH,
                    () -> chatModel.chat(extractionPrompt));
            List<String> facts = parseFacts(response);
            List<String> kept = facts.subList(0, Math.min(facts.size(), MAX_FACTS_PER_EXTRACTION));
            int dropped = facts.size() - kept.size();

            int stored = 0;
            int failed = 0;
            for (String fact : kept) {
                try {
                    factStore.store(fact, Map.of("source", MemorySource.SEMANTIC_EXTRACTOR.value()));
                    stored++;
                    Log.debugf("Semantic fact extracted: %s", fact);
                } catch (Exception e) {
                    failed++;
                    Log.warnf("Failed to store a semantic fact (%s)", e.getClass().getSimpleName());
                    Log.debugf(e, "Failed to store semantic fact: %s", fact);
                }
            }
            Log.infof("Semantic extraction: %d facts stored, %d failed, %d dropped over the cap",
                    stored, failed, dropped);
        } catch (BulkheadException busy) {
            Log.info("Skipped semantic extraction because the background model is busy");
        } catch (Exception e) {
            Log.errorf(e, "Failed to extract semantic facts");
        }
    }

    static List<ChatMessage> latestExchange(Iterable<ChatMessage> messages) {
        ChatMessage user = null;
        ChatMessage answer = null;
        for (ChatMessage message : messages) {
            if (message instanceof UserMessage) {
                user = message;
                answer = null;
            } else if (message instanceof AiMessage ai && user != null && !ai.hasToolExecutionRequests()) {
                answer = message;
            }
        }
        if (user == null)
            return List.of();
        return answer == null ? List.of(user) : List.of(user, answer);
    }

    /**
     * Keeps only bullet lines that look like a sentence: the model may answer with a JSON array, a
     * code fence or a preamble, and none of those are facts.
     */
    static List<String> parseFacts(String response) {
        List<String> facts = new ArrayList<>();
        if (response == null || response.isBlank())
            return facts;

        for (String line : response.split("\n")) {
            String stripped = line.strip();
            if (!stripped.startsWith(BULLET))
                continue;

            String fact = stripped.substring(BULLET.length()).strip();
            if (isFact(fact)) {
                facts.add(fact);
            }
        }
        return facts;
    }

    static boolean isFact(String fact) {
        if (fact.length() < MIN_FACT_LENGTH || fact.length() > MAX_FACT_LENGTH)
            return false;
        if (STRUCTURAL_START.indexOf(fact.charAt(0)) >= 0)
            return false;
        return fact.chars().anyMatch(Character::isLetter);
    }
}
