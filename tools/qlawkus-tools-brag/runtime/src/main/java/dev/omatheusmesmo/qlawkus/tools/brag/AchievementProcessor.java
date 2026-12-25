package dev.omatheusmesmo.qlawkus.tools.brag;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.ChatCompletedEvent;
import dev.omatheusmesmo.qlawkus.cognition.ConversationFormatter;
import dev.omatheusmesmo.qlawkus.cognition.LatestTurn;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;
import io.quarkus.narayana.jta.QuarkusTransaction;

@ApplicationScoped
public class AchievementProcessor {

    static final TurnQuestion QUESTION = new TurnQuestion("achievement",
            "Is the user telling about a piece of work they completed, such as a release, a fix, a feature or a migration?");

    private final ChatModel chatModel;
    private final BragConfig config;
    private final TurnGates turnGates;
    private final BragDatabase database;
    private final SecretRedactor redactor;

    @Inject
    public AchievementProcessor(ChatModel chatModel, BragConfig config, TurnGates turnGates, BragDatabase database,
            SecretRedactor redactor) {
        this.chatModel = chatModel;
        this.config = config;
        this.turnGates = turnGates;
        this.database = database;
        this.redactor = redactor;
    }

    void onChatCompleted(@ObservesAsync ChatCompletedEvent event) {
        if (!config.enabled() || !config.impactTranslationEnabled() || !database.isActive())
            return;
        List<ChatMessage> exchange = LatestTurn.exchange(event.messages());
        if (exchange.isEmpty())
            return;
        if (!turnGates.worthIt(QUESTION, exchange))
            return;

        extractAndStore(exchange);
    }

    public void extractAndStore(Iterable<ChatMessage> messages) {
        String achievement = detectAchievement(messages);
        if (achievement == null || achievement.isBlank())
            return;

        persistAchievement(achievement);
    }

    public String detectAchievement(Iterable<ChatMessage> messages) {
        String conversation = ConversationFormatter.format(LatestTurn.exchange(messages));

        String prompt = """
                Analyze this conversation and determine if the user completed a meaningful \
                engineering task. An engineering task is something like: fixing a bug, adding \
                a feature, refactoring code, improving performance, writing tests, deploying \
                a service, or solving a technical problem.

                If an engineering task was completed, return a single concise sentence \
                describing what was accomplished. Use active voice and focus on the outcome.

                If no engineering task was completed, return nothing (empty response).

                Conversation:
                %s""".formatted(conversation);

        try {
            String response = WorkloadContext.callAs(WorkloadContext.BATCH, () -> chatModel.chat(prompt));
            if (response == null || response.isBlank() || response.strip().equalsIgnoreCase("none")) {
                return null;
            }
            return response.strip();
        } catch (Exception e) {
            FailureSummary failure = FailureSummary.of(e, redactor::redact);
            Log.warnf("Achievement detection LLM call failed error=%s cause=%s", failure.error(), failure.cause());
            return null;
        }
    }

    /**
     * Records the achievement with its business impact. The model is asked for the impact between two short
     * transactions, never inside one: the reaper cancels a transaction after 60 seconds, and a slow model
     * would take the entry with it (#842). The duplicate is checked again when the entry is written, since
     * another run may have recorded it while the model was answering.
     */
    public void persistAchievement(String achievement) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        boolean recorded = QuarkusTransaction.requiringNew()
                .call(() -> BragEntry.findDuplicate(today, achievement, null) != null);
        if (recorded) {
            Log.debugf("Duplicate achievement skipped: %s", achievement);
            return;
        }

        String impact = impactOrNull(achievement);
        QuarkusTransaction.requiringNew().run(() -> storeEntry(today, achievement, impact));
    }

    private String impactOrNull(String achievement) {
        try {
            String impact = translateImpact(achievement);
            return impact == null || impact.isBlank() ? null : impact;
        } catch (Exception e) {
            FailureSummary failure = FailureSummary.of(e, redactor::redact);
            Log.warnf("Impact translation failed for auto-detected achievement error=%s cause=%s", failure.error(),
                    failure.cause());
            return null;
        }
    }

    private void storeEntry(LocalDate today, String achievement, String impact) {
        if (BragEntry.findDuplicate(today, achievement, null) != null) {
            Log.debugf("Duplicate achievement skipped: %s", achievement);
            return;
        }
        BragEntry entry = new BragEntry();
        entry.date = today;
        entry.achievement = achievement;
        entry.deleted = false;
        entry.impact = impact;
        entry.persist();
        Log.info("Auto-detected achievement recorded");
        Log.debugf("Auto-detected achievement: %s", achievement);
    }

    public String translateImpact(String achievement) {
        String prompt = """
                Convert this technical achievement into a concise business-impact statement. \
                Focus on outcomes, value delivered, and relevance to stakeholders.

                Rules:
                - Write one or two sentences maximum.
                - Use active voice and business language.
                - If the achievement is purely technical with no clear business impact, \
                reframe it in terms of reliability, efficiency, or risk reduction.
                - Do not add information that is not implied by the achievement.

                Achievement: %s""".formatted(achievement);

        return WorkloadContext.callAs(WorkloadContext.BATCH, () -> chatModel.chat(prompt));
    }
}
