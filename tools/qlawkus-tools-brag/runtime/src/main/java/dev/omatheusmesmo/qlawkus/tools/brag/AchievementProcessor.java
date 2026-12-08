package dev.omatheusmesmo.qlawkus.tools.brag;

import java.time.LocalDate;
import java.time.ZoneOffset;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.ChatCompletedEvent;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.quarkus.logging.Log;

@ApplicationScoped
public class AchievementProcessor {

    static final TurnQuestion QUESTION = new TurnQuestion("achievement",
            "Is the user telling about a piece of work they completed, such as a release, a fix, a feature or a migration?");

    @Inject
    ChatModel chatModel;

    @Inject
    BragConfig config;

    @Inject
    TurnGates turnGates;

    @Inject
    BragDatabase database;

    void onChatCompleted(@ObservesAsync ChatCompletedEvent event) {
        if (!config.enabled() || !config.impactTranslationEnabled() || !database.isActive())
            return;
        if (event.messages().isEmpty())
            return;
        if (!turnGates.worthIt(QUESTION, event.messages()))
            return;

        extractAndStore(event.messages());
    }

    public void extractAndStore(Iterable<ChatMessage> messages) {
        String achievement = detectAchievement(messages);
        if (achievement == null || achievement.isBlank())
            return;

        persistAchievement(achievement);
    }

    public String detectAchievement(Iterable<ChatMessage> messages) {
        StringBuilder conversation = new StringBuilder();
        for (ChatMessage m : messages) {
            conversation.append(m.type().name()).append(": ").append(m).append("\n");
        }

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
            Log.warnf(e, "Achievement detection LLM call failed");
            return null;
        }
    }

    @Transactional
    public void persistAchievement(String achievement) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        BragEntry existing = BragEntry.findDuplicate(today, achievement, null);
        if (existing != null) {
            Log.debugf("Duplicate achievement skipped: %s", achievement);
            return;
        }

        BragEntry entry = new BragEntry();
        entry.date = today;
        entry.achievement = achievement;
        entry.deleted = false;

        try {
            String impact = translateImpact(achievement);
            if (impact != null && !impact.isBlank()) {
                entry.impact = impact;
            }
        } catch (Exception e) {
            Log.warnf(e, "Impact translation failed for auto-detected achievement");
        }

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
