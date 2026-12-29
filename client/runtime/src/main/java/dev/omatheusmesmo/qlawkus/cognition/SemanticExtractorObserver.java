package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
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

    private final ChatModel chatModel;
    private final FactStore factStore;
    private final AgentConfig agentConfig;
    private final TurnGates turnGates;
    private final TransientStateGuard transientState;
    private final OutsideContent outside;

    @Inject
    public SemanticExtractorObserver(ChatModel chatModel, FactStore factStore, AgentConfig agentConfig, TurnGates turnGates,
            TransientStateGuard transientState, OutsideContent outside) {
        this.chatModel = chatModel;
        this.factStore = factStore;
        this.agentConfig = agentConfig;
        this.turnGates = turnGates;
        this.transientState = transientState;
        this.outside = outside;
    }

    void onChatCompleted(@ObservesAsync ChatCompletedEvent event) {
        if (!agentConfig.semanticExtractor().enabled())
            return;
        List<ChatMessage> exchange = LatestTurn.exchange(event.messages());
        if (exchange.isEmpty() || LatestTurn.startedByProgram(exchange).isPresent()
                || keptByTheAgent(LatestTurn.messages(event.messages())))
            return;
        if (!turnGates.worthIt(QUESTION, exchange))
            return;

        extractAndStore(event.messages());
    }

    /**
     * The agent reads the same message, and once it stores what the owner said this pass only finds it again in other
     * words, which leaves two facts for the memory review to merge.
     */
    private static boolean keptByTheAgent(List<ChatMessage> turn) {
        return turn.stream().anyMatch(message -> message instanceof ToolExecutionResultMessage result
                && RememberFactTool.NAME.equals(result.toolName()) && result.hasSingleText()
                && result.text().startsWith(RememberFactTool.STORED));
    }

    /** Reads what was said in the last turn of {@code messages}, whose tools tell where the facts come from. */
    public void extractAndStore(List<ChatMessage> messages) {
        try {
            List<ChatMessage> exchange = LatestTurn.exchange(messages);
            if (exchange.isEmpty())
                return;

            String conversation = ConversationFormatter.format(exchange);

            String extractionPrompt = """
                    Extract factual information and user preferences from this conversation.
                    Return each fact as a separate line prefixed with '- ': one short sentence about the user that will still matter in another conversation, such as who they are, the people in their life, what they do, like or avoid, how they want things done, and their plans and dates. Use only what the user said. What they ask for at this moment, what was answered and what was done to a file are not facts about them. If there is nothing to keep, return nothing at all.
                    Do not return statements about whether a tool, login, service or build is currently working or authenticated: they describe one moment of one task, not the user.

                    Conversation:
                    %s"""
                    .formatted(conversation);

            String response = WorkloadContext.callAs(WorkloadContext.BATCH,
                    () -> chatModel.chat(extractionPrompt));
            List<String> facts = parseFacts(response).stream()
                    .filter(fact -> !transientState.isTransient(fact))
                    .toList();
            List<String> kept = facts.subList(0, Math.min(facts.size(), MAX_FACTS_PER_EXTRACTION));
            int dropped = facts.size() - kept.size();

            FactOrigin origin = outside.sinceTheOwnerWrote(messages).isPresent() ? FactOrigin.EXTERNAL : FactOrigin.INFERRED;
            int stored = 0;
            int failed = 0;
            for (String fact : kept) {
                try {
                    factStore.store(fact, Map.of(
                            "source", MemorySource.SEMANTIC_EXTRACTOR.value(),
                            FactStore.STORED_AT, Instant.now().toString(),
                            FactOrigin.KEY, origin.value()));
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
