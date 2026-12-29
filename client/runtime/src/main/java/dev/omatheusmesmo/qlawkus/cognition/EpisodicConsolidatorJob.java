package dev.omatheusmesmo.qlawkus.cognition;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.cognition.JournalDays.Outcome;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

@ApplicationScoped
public class EpisodicConsolidatorJob {
    /** What an older version stored as the journal when the model failed. */
    static final String ERROR_PREFIX = "Consolidation failed for ";

    private final AgentMeters meters;
    private final ChatModel chatModel;
    private final FactStore factStore;
    private final WorkingMemoryStore workingMemoryStore;
    private final EpisodicStore episodicStore;
    private final ActivityLog activityLog;
    private final JournalDays days;
    private final SecretRedactor redactor;
    private final OutsideContent outside;

    @Inject
    public EpisodicConsolidatorJob(AgentMeters meters, ChatModel chatModel, FactStore factStore,
            WorkingMemoryStore workingMemoryStore, EpisodicStore episodicStore, ActivityLog activityLog, JournalDays days,
            SecretRedactor redactor, OutsideContent outside) {
        this.meters = meters;
        this.chatModel = chatModel;
        this.factStore = factStore;
        this.workingMemoryStore = workingMemoryStore;
        this.episodicStore = episodicStore;
        this.activityLog = activityLog;
        this.days = days;
        this.redactor = redactor;
        this.outside = outside;
    }

    @Scheduled(identity = "episodic-consolidator", concurrentExecution = ConcurrentExecution.SKIP, cron = "{qlawkus.consolidator.cron:0 0 3 * * ?}")
    void consolidate() {
        WorkloadContext.runAs(WorkloadContext.BATCH,
                () -> meters.timeJob("episodic-consolidator", this::consolidateNow));
    }

    public void consolidateNow() {
        LocalDate yesterday = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        long startedNanos = System.nanoTime();
        JobLog.Run run = JobLog.start("episodic-consolidator");
        String outcome = "failed";
        try {
            run.count("date", yesterday);
            outcome = consolidateDate(yesterday);
            run.count("outcome", outcome).count("retried", consolidateRetries(yesterday));
            run.finish();
        } catch (RuntimeException e) {
            outcome = "failed";
            run.fail(e);
            throw e;
        } finally {
            ActivityRecorder.recordJob(activityLog, "episodic-consolidator", outcome, startedNanos);
        }
    }

    /**
     * Tries again the days whose summary failed on an earlier run and still have attempts left, except
     * {@code today}'s own target, which the run has just handled. Returns how many were tried.
     */
    int consolidateRetries(LocalDate handled) {
        int retried = 0;
        for (LocalDate date : days.toRetry()) {
            if (!date.equals(handled)) {
                consolidateDate(date);
                retried++;
            }
        }
        return retried;
    }

    /**
     * Consolidates one day and reports what it did: {@code reembedded} when the journal existed and only
     * its embedding was repaired, {@code skipped} when the day had no messages, {@code stored} when a new
     * journal was written, {@code failed} when the summary could not be made. A failed day stores nothing,
     * is recorded in {@link JournalDays} with the class of the cause, and is tried again on a later run.
     * A journal that holds an error text from an earlier version is removed first, so its day is summarized
     * again instead of looking done.
     */
    public String consolidateDate(LocalDate date) {
        if (episodicStore.existsForDate(date)) {
            if (!holdsAnError(date)) {
                Log.debugf("Journal already exists for %s, re-asserting its embedding", date);
                embedExistingJournal(date);
                return "reembedded";
            }
            Log.warnf("The journal for %s holds an error text, not a summary; summarizing the day again", date);
            try {
                episodicStore.deleteForDate(date);
            } catch (RuntimeException e) {
                return failed(date, "remove the error journal", e);
            }
        }

        List<ChatMessage> messages = workingMemoryStore.findByDateRange(date);
        if (messages.isEmpty()) {
            Log.debugf("No messages found for %s, skipping", date);
            days.record(date, Outcome.EMPTY, "");
            return "skipped";
        }

        String summary;
        try {
            summary = summarizeMessages(messages, date);
        } catch (RuntimeException e) {
            return failed(date, "summarize messages", e);
        }
        try {
            episodicStore.storeEpisode(date, summary, messages.size());
        } catch (RuntimeException e) {
            return failed(date, "store the journal", e);
        }

        embedSummary(date, summary, messages);
        days.record(date, Outcome.OK, "");
        return "stored";
    }

    private String failed(LocalDate date, String step, RuntimeException failure) {
        FailureSummary summary = FailureSummary.of(failure, redactor::redact);
        Log.warnf("Failed to %s for %s error=%s cause=%s", step, date, summary.error(), summary.cause());
        days.record(date, Outcome.FAILED, summary.error());
        return "failed";
    }

    private boolean holdsAnError(LocalDate date) {
        return episodicStore.listJournals().stream()
                .filter(journal -> date.equals(journal.date()))
                .anyMatch(journal -> journal.summary() != null && journal.summary().startsWith(ERROR_PREFIX));
    }

    /**
     * Re-embeds the journal already stored for a date. The journal is written before it is embedded,
     * so anything landing between the two steps - a SIGTERM during a rollout, or an embed failure that
     * only warned - leaves an entry no retrieval can reach, and {@code existsForDate} would then skip
     * that day for good. The fact store dedups by content hash, so this costs a hash lookup on a day
     * that was already embedded and repairs the day that was not. It never re-summarizes: the stored
     * text is the summary, so rebuilding it would spend a model call to recreate what already exists.
     */
    void embedExistingJournal(LocalDate date) {
        episodicStore.listJournals().stream()
                .filter(journal -> date.equals(journal.date()))
                .findFirst()
                .ifPresent(journal -> embedSummary(date, journal.summary(), workingMemoryStore.findByDateRange(date)));
    }

    /**
     * Makes the journal of a day searchable. It is one text for the whole day, so a single message with outside content
     * marks it, and so does a day whose messages are gone, since nothing says any more what they held.
     */
    void embedSummary(LocalDate date, String summary, List<ChatMessage> messages) {
        try {
            Map<String, Object> metadata = new HashMap<>(
                    Map.of("source", MemorySource.EPISODIC_CONSOLIDATOR.value(), "date", date.toString()));
            if (messages.isEmpty() || messages.stream().anyMatch(message -> outside.broughtBy(message).isPresent())) {
                metadata.put(FactOrigin.KEY, FactOrigin.EXTERNAL.value());
            }
            factStore.store(summary, metadata);
        } catch (Exception e) {
            Log.warnf(e, "Failed to embed journal summary for %s", date);
        }
    }

    public String summarizeMessages(List<ChatMessage> messages, LocalDate date) {
        String conversation = ConversationFormatter.format(messages);

        String prompt = """
                Summarize this day's conversation into a concise journal entry.
                Focus on: key topics discussed, decisions made, user preferences revealed, and notable interactions.
                Write in third person, past tense. Be factual and brief.

                Date: %s
                Messages (%d):
                %s""".formatted(date, messages.size(), conversation);

        String summary = chatModel.chat(prompt);
        if (summary == null || summary.isBlank()) {
            throw new IllegalStateException("The model returned an empty summary");
        }
        return summary;
    }
}
