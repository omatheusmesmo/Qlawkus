package dev.omatheusmesmo.qlawkus.agent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import io.quarkiverse.langchain4j.compaction.CompactionContext;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;
import io.quarkiverse.langchain4j.compaction.CompactionStrategy;
import io.quarkiverse.langchain4j.compaction.Conversation;
import io.quarkiverse.langchain4j.compaction.ToolOutputArchive;
import io.quarkiverse.langchain4j.compaction.runtime.CompactionConfig;
import io.smallrye.common.annotation.Identifier;

/**
 * Prunes oversized {@link ToolExecutionResultMessage} outputs from earlier {@code TOOL_EXCHANGE} rounds
 * within a single invocation while keeping the most recent {@code keepLastTurns} tool rounds intact.
 *
 * <p>
 * Unlike upstream {@code tool-output-pruning}, which counts whole user-initiated turns and therefore
 * treats a multi-round tool loop inside one background worker invocation as a single turn, this strategy
 * counts individual {@link Conversation.Kind#TOOL_EXCHANGE} segments so long research loops compact
 * between tool calls without losing the most recent tool observation.
 */
@ApplicationScoped
@Identifier(ToolOutputRoundPruningStrategy.NAME)
public class ToolOutputRoundPruningStrategy implements CompactionStrategy {

    public static final String NAME = "tool-output-round-pruning";

    /**
     * What the strategy prunes: tool outputs of at least {@code minChars} characters, outside the last
     * {@code keepLastRounds} tool exchanges, leaving a preview of {@code previewChars} characters. A negative count
     * or length is raised to its floor: no rounds kept, one character minimum, no preview.
     */
    public record Options(int keepLastRounds, int minChars, int previewChars, boolean retrievalTool) {

        public Options {
            keepLastRounds = Math.max(0, keepLastRounds);
            minChars = Math.max(1, minChars);
            previewChars = Math.max(0, previewChars);
        }
    }

    private final Supplier<Options> options;
    private final ToolOutputArchive archive;

    @Inject
    public ToolOutputRoundPruningStrategy(CompactionConfig config, ToolOutputArchive archive) {
        this(() -> crewOptions(config), archive);
    }

    /**
     * Prunes with fixed options instead of those of the {@code crew} compaction profile.
     */
    public ToolOutputRoundPruningStrategy(Options options, ToolOutputArchive archive) {
        this(() -> options, archive);
    }

    private ToolOutputRoundPruningStrategy(Supplier<Options> options, ToolOutputArchive archive) {
        this.options = options;
        this.archive = archive;
    }

    private static Options crewOptions(CompactionConfig config) {
        CompactionConfig.Profile profile = config.hasProfile(RoutingChatMemoryProvider.CREW_PROFILE)
                ? config.profile(RoutingChatMemoryProvider.CREW_PROFILE)
                : config.defaultProfile();
        CompactionConfig.Profile.ToolOutputPruning pruning = profile.toolOutputPruning();
        return new Options(pruning.keepLastTurns(), pruning.minChars(), pruning.previewChars(),
                pruning.retrieval() == CompactionConfig.Profile.ToolOutputPruning.Retrieval.TOOL);
    }

    @Override
    public List<ChatMessage> compact(Conversation conversation, CompactionContext context) {
        Options pruning = options.get();
        int keepLastRounds = pruning.keepLastRounds();
        int minChars = pruning.minChars();
        int previewChars = pruning.previewChars();
        boolean retrievalTool = pruning.retrievalTool();

        List<Conversation.Segment> segments = conversation.segments();
        List<Integer> exchangeIndices = new ArrayList<>();
        for (int i = 0; i < segments.size(); i++) {
            if (segments.get(i).kind() == Conversation.Kind.TOOL_EXCHANGE) {
                exchangeIndices.add(i);
            }
        }
        int pruneCountLimit = exchangeIndices.size() - keepLastRounds;
        if (pruneCountLimit <= 0) {
            return conversation.toMessages();
        }
        Set<Integer> pruneTargets = new HashSet<>(exchangeIndices.subList(0, pruneCountLimit));

        List<Conversation.Segment> updatedSegments = new ArrayList<>(segments.size());
        int prunedCount = 0;
        long charsPruned = 0;
        for (int i = 0; i < segments.size(); i++) {
            Conversation.Segment segment = segments.get(i);
            if (!pruneTargets.contains(i)) {
                updatedSegments.add(segment);
                continue;
            }
            List<ChatMessage> updatedMessages = new ArrayList<>(segment.messages().size());
            for (ChatMessage message : segment.messages()) {
                if (message instanceof ToolExecutionResultMessage result
                        && !CompactionMessages.isDerived(result)
                        && result.text() != null
                        && result.text().length() >= minChars) {
                    updatedMessages.add(pruneResult(result, context, previewChars, retrievalTool));
                    prunedCount++;
                    charsPruned += result.text().length();
                } else {
                    updatedMessages.add(message);
                }
            }
            updatedSegments.add(new Conversation.Segment(segment.kind(), updatedMessages));
        }
        if (prunedCount > 0) {
            context.note(NAME, "pruned " + prunedCount + " tool outputs (" + charsPruned + " chars)");
        }
        return conversation.assemble(updatedSegments);
    }

    @Override
    public String description() {
        return "Prunes oversized tool outputs outside the most recent tool exchange rounds";
    }

    private ToolExecutionResultMessage pruneResult(
            ToolExecutionResultMessage result,
            CompactionContext context,
            int previewChars,
            boolean retrievalTool) {
        String text = result.text();
        String preview = text.substring(0, Math.min(previewChars, text.length())).replace('\n', ' ');
        StringBuilder stub = new StringBuilder("[Output of ")
                .append(result.toolName())
                .append(" pruned (")
                .append(text.length())
                .append(" chars). Preview: ")
                .append(preview)
                .append("...");
        if (retrievalTool) {
            String reference = archive.put(context.memoryId(), result.id(), text);
            if (reference != null) {
                stub.append(" Read it with retrieveToolOutput reference=\"")
                        .append(reference)
                        .append('"');
            }
        }
        stub.append(']');
        return CompactionMessages.replaceToolResult(result, stub.toString(), CompactionMessages.KIND_PRUNED);
    }
}
