package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.RoutingChatMemoryProvider;
import io.quarkiverse.langchain4j.compaction.CompactionContext;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;
import io.quarkiverse.langchain4j.compaction.CompactionStrategy;
import io.quarkiverse.langchain4j.compaction.Conversation;
import io.quarkiverse.langchain4j.compaction.Summarizer;
import io.quarkiverse.langchain4j.compaction.runtime.CompactionConfig;
import io.quarkiverse.langchain4j.compaction.strategies.AnchoredSummaryStrategy;
import io.smallrye.common.annotation.Identifier;

/**
 * Compaction strategy for owner conversations that anchors deterministic {@link TaskCheckpoint} sections across both
 * multi-turn summaries and single-turn long loops. When a turn does not cross the multi-turn threshold, no summary
 * model call is made; when the summary model runs, ledger-known sections overwrite the model's text for the same
 * heading so blockers, edited files and active files survive compaction.
 */
@ApplicationScoped
@Identifier(CheckpointAnchoredSummaryStrategy.NAME)
public class CheckpointAnchoredSummaryStrategy implements CompactionStrategy {

    public static final String NAME = "checkpoint-anchored-summary";

    private final Supplier<AnchoredSummaryStrategy.Options> options;
    private final Summarizer summarizer;
    private final TaskLedgers ledgers;

    @Inject
    public CheckpointAnchoredSummaryStrategy(
            CompactionConfig config,
            Summarizer summarizer,
            TaskLedgers ledgers) {
        this(() -> ownerOptions(config), summarizer, ledgers);
    }

    /**
     * Builds the strategy with fixed options for unit tests without a running Quarkus config tree.
     */
    public CheckpointAnchoredSummaryStrategy(
            AnchoredSummaryStrategy.Options options,
            Summarizer summarizer,
            TaskLedgers ledgers) {
        this(() -> options, summarizer, ledgers);
    }

    private CheckpointAnchoredSummaryStrategy(
            Supplier<AnchoredSummaryStrategy.Options> options,
            Summarizer summarizer,
            TaskLedgers ledgers) {
        this.options = options;
        this.summarizer = summarizer;
        this.ledgers = ledgers;
    }

    private static AnchoredSummaryStrategy.Options ownerOptions(CompactionConfig config) {
        CompactionConfig.Profile profile = config.hasProfile(RoutingChatMemoryProvider.OWNER_PROFILE)
                ? config.profile(RoutingChatMemoryProvider.OWNER_PROFILE)
                : config.defaultProfile();
        CompactionConfig.Profile.Summary summary = profile.summary();
        return new AnchoredSummaryStrategy.Options(summary.anchorTurns(), summary.keepLastTurns(), summary.maxWords());
    }

    @Override
    public List<ChatMessage> compact(Conversation conversation, CompactionContext context) {
        Optional<TaskCheckpoint> checkpoint = ledgers.checkpointForCompaction(
                context.memoryId(), conversation.toMessages());
        AnchoredSummaryStrategy.Options current = options.get();
        AnchoredSummaryStrategy delegate = new AnchoredSummaryStrategy(current, summarizer);
        if (checkpoint.isEmpty()) {
            return delegate.compact(conversation, context);
        }

        TaskCheckpoint cp = checkpoint.get();
        if (conversation.turns().size() <= current.anchorTurns() + current.keepLastTurns()) {
            UserMessage anchor = CompactionMessages.summary(cp.render());
            context.note(NAME, "anchored checkpoint without a model call at step " + cp.round());
            return assembleWithAnchor(
                    conversation.system(), anchor, conversation.segments(), conversation.latestQuestion(), context);
        }

        List<ChatMessage> summarized = delegate.compact(conversation, context);
        List<ChatMessage> merged = new ArrayList<>(summarized.size());
        boolean sawSummary = false;
        UserMessage mergedSummary = null;
        for (ChatMessage message : summarized) {
            if (!sawSummary && CompactionMessages.isSummary(message)) {
                mergedSummary = CompactionMessages.summary(
                        cp.mergeWithModelSummary(CompactionMessages.text(message)));
                merged.add(mergedSummary);
                sawSummary = true;
            } else {
                merged.add(message);
            }
        }
        if (!sawSummary) {
            UserMessage anchor = CompactionMessages.summary(cp.render());
            context.note(NAME, "inserted checkpoint fallback anchor at step " + cp.round());
            return assembleWithAnchor(
                    conversation.system(), anchor, conversation.segments(), conversation.latestQuestion(), context);
        }
        context.note(NAME, "merged checkpoint sections into summary at step " + cp.round());
        if (context.fits(merged)) {
            return merged;
        }
        Conversation parsed = Conversation.parse(merged);
        return assembleWithAnchor(parsed.system(), mergedSummary, parsed.segments(), parsed.latestQuestion(), context);
    }

    @Override
    public String description() {
        AnchoredSummaryStrategy.Options current = options.get();
        return "Merges deterministic task checkpoints with anchored summaries (anchorTurns="
                + current.anchorTurns() + ", keepLastTurns=" + current.keepLastTurns() + ")";
    }

    private static List<ChatMessage> assembleWithAnchor(
            List<ChatMessage> system,
            UserMessage anchor,
            List<Conversation.Segment> segments,
            Conversation.Segment latestQuestion,
            CompactionContext context) {
        int target = context.budget().target();
        int used = context.tokens(system) + context.tokens(List.of(anchor));
        if (latestQuestion != null) {
            used += context.tokens(latestQuestion.messages());
        }

        List<Conversation.Segment> tail = new ArrayList<>();
        for (int i = segments.size() - 1; i >= 0; i--) {
            Conversation.Segment segment = segments.get(i);
            if (segment.kind() == Conversation.Kind.SUMMARY) {
                continue;
            }
            int segmentTokens = segment == latestQuestion ? 0 : context.tokens(segment.messages());
            if (segment != latestQuestion && used + segmentTokens > target && !tail.isEmpty()) {
                break;
            }
            tail.addFirst(segment);
            used += segmentTokens;
        }

        List<ChatMessage> out = new ArrayList<>(system);
        out.add(anchor);
        boolean tailHasLatest = latestQuestion != null && tail.stream().anyMatch(segment -> segment == latestQuestion);
        if (latestQuestion != null && !tailHasLatest) {
            out.addAll(latestQuestion.messages());
        }
        for (Conversation.Segment segment : tail) {
            out.addAll(segment.messages());
        }
        return out;
    }
}
