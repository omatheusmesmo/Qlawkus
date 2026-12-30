package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillContentGuard;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import io.quarkus.logging.Log;

/**
 * Asks the model whether a turn holds a procedure worth keeping, and keeps it. The model sees the skills that exist, so
 * a turn that did what one of them covers improves that one. An improvement takes a second call, which shows the steps
 * that are there: written from the name and the description alone, it would lose the ones the turn did not repeat.
 */
@ApplicationScoped
public class SkillDistiller {

    /** What became of one turn. */
    public enum Outcome {
        NONE,
        NEW,
        UPDATED,
        UNCHANGED,
        /** The turn belongs to a skill that is not the agent's to change. */
        PROTECTED,
        /** The model wrote something that only works once or only here. */
        REFUSED,
        INVALID,
        BUSY,
        FAILED;

        public String tag() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final String JUDGE = """
            You keep the reusable skills (how-to procedures) of an agent few and good.
            Decide whether the turn below holds a procedure worth keeping. Most turns do not.

            Skills that exist:
            %s

            Keep a procedure only when the same steps will be followed again on other input. Answer NONE for:
            - a task done once, such as installing or setting up something
            - what holds only for this owner, this machine, one account or one address
            - steps that mean nothing without a concrete identifier, date, link or name
            - the agent correcting its own mistake or working around a failure of the moment

            Respond with EXACTLY one of these three:

            NONE

            UPDATE: <name of the existing skill that covers this kind of task, even with other input, words or destination>

            NEW: <short-kebab-case-name>
            WHY: <which future request needs it, and why no existing skill serves>
            DESCRIPTION: <one concise line>
            ---
            <the procedure as ordered Markdown steps, with a placeholder such as <channel> for whatever changes>

            Turn:
            %s""";

    private static final String IMPROVE = """
            An agent follows this skill:

            DESCRIPTION: %s
            ---
            %s

            The turn below did this kind of task. Usually it only followed the skill: then respond with exactly UNCHANGED.
            When it showed that a step is missing, wrong or out of order, respond with the whole improved skill. Keep every
            step that still holds, stay as general as the skill is, and write a placeholder such as <channel> for whatever
            changes from one time to the next. Use EXACTLY this format:

            DESCRIPTION: <one concise line>
            ---
            <the procedure as ordered Markdown steps>

            Turn:
            %s""";

    private static final Pattern UNCHANGED = Pattern.compile("(?is)UNCHANGED\\b.*");

    private final ChatModel chatModel;
    private final SkillStore skillStore;
    private final BundledSkills bundled;
    private final OutsideContent outside;
    private final SkillContentGuard guard;

    @Inject
    public SkillDistiller(ChatModel chatModel, SkillStore skillStore, BundledSkills bundled, OutsideContent outside,
            SkillContentGuard guard) {
        this.chatModel = chatModel;
        this.skillStore = skillStore;
        this.bundled = bundled;
        this.outside = outside;
        this.guard = guard;
    }

    /** Distills the last turn of {@code messages}. */
    public Outcome distill(List<ChatMessage> messages) {
        try {
            String turn = LatestTurn.transcript(LatestTurn.messages(messages));
            boolean exposed = outside.sinceTheOwnerWrote(messages).isPresent();
            List<SkillSummary> known = skillStore.index();
            return switch (SkillVerdict.of(ask(JUDGE.formatted(list(known), turn)))) {
                case SkillVerdict.Nothing _ -> Outcome.NONE;
                case SkillVerdict.Unreadable _ -> Outcome.INVALID;
                case SkillVerdict.Improve(String name) -> find(name, known)
                        .map(skill -> improve(skill, known, turn, exposed)).orElse(Outcome.INVALID);
                case SkillVerdict.Create(Skill skill) -> find(skill.name(), known)
                        .map(existing -> improve(existing, known, turn, exposed))
                        .orElseGet(() -> save(skill, exposed, Outcome.NEW));
            };
        } catch (BulkheadException busy) {
            Log.info("Skipped skill distillation because the background model is busy");
            return Outcome.BUSY;
        } catch (Exception e) {
            Log.errorf(e, "Failed to distill skill from conversation");
            return Outcome.FAILED;
        }
    }

    private Outcome improve(Skill skill, List<SkillSummary> known, String turn, boolean exposed) {
        if (isProtected(skill, known)) {
            return Outcome.PROTECTED;
        }
        String answer = ask(IMPROVE.formatted(skill.description(), skill.body(), turn));
        if (answer == null || UNCHANGED.matcher(answer.strip()).matches()) {
            return Outcome.UNCHANGED;
        }
        SkillText text = SkillText.of(answer);
        if (text.steps().isEmpty()) {
            return Outcome.INVALID;
        }
        Skill improved = new Skill(skill.name(), text.header("DESCRIPTION").orElse(skill.description()), text.steps());
        if (improved.equals(new Skill(skill.name(), skill.description(), skill.body().strip()))) {
            return Outcome.UNCHANGED;
        }
        return save(improved, exposed || OutsideMarks.isIn(skill.body()), Outcome.UPDATED);
    }

    private Outcome save(Skill skill, boolean fromOutside, Outcome outcome) {
        Optional<String> refusal = guard.refusal(skill);
        if (refusal.isPresent()) {
            Log.infof("Skill not distilled (%s): %s", skill.name(), refusal.get());
            return Outcome.REFUSED;
        }
        skillStore.save(fromOutside ? new Skill(skill.name(), skill.description(), OutsideMarks.onSkill(skill.body())) : skill);
        Log.infof("Skill distilled (%s): %s", outcome.tag(), skill.name());
        return outcome;
    }

    /**
     * Whether a passive change would undo a choice of the owner (a pin), hide the skill that comes with an extension, cut
     * the tie of an installed one to its source, or rewrite steps the model cannot read whole.
     */
    private boolean isProtected(Skill skill, List<SkillSummary> known) {
        return known.stream().anyMatch(summary -> summary.pinned() && summary.name().equals(skill.name()))
                || bundled.get(skill.name()).filter(skill::equals).isPresent()
                || skillStore.originOf(skill.name()).isPresent()
                || OutsideMarks.isOnInstalled(skill.body())
                || skill.body().length() > LatestTurn.MAX_CHARS;
    }

    /** A skill by its name however it is written, or an archived one, which the index does not list, by its exact name. */
    private Optional<Skill> find(String kebab, List<SkillSummary> known) {
        return known.stream().map(SkillSummary::name).filter(name -> SkillVerdict.kebab(name).equals(kebab)).findFirst()
                .flatMap(skillStore::get)
                .or(() -> skillStore.get(kebab));
    }

    private static String list(List<SkillSummary> known) {
        return known.isEmpty() ? "(none)"
                : known.stream().map(skill -> "- " + skill.name() + ": " + skill.description())
                        .collect(Collectors.joining("\n"));
    }

    private String ask(String prompt) {
        return WorkloadContext.callAs(WorkloadContext.BATCH, () -> chatModel.chat(prompt));
    }
}
