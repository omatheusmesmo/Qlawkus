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
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillContentGuard;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.logging.Log;

/**
 * Asks the model whether a turn holds a procedure worth keeping, and proposes it to the owner. The model sees the
 * skills that exist, so a turn that did what one of them covers improves that one. An improvement takes a second call,
 * which shows the steps that are there: written from the name and the description alone, it would lose the ones the turn
 * did not repeat.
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
        /** A new procedure under its own name, which repeats a skill that is not the agent's to change. */
        DUPLICATE,
        /** Whether a new procedure repeats a skill could not be found out, so it is not kept. */
        UNVERIFIED,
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

    private static final String COMPARE = """
            Two skills (how-to procedures) of an agent are below. Decide whether they are the same kind of task, even with
            other input, words, order of steps or destination, so that one skill would serve both. Two different things done
            in the same place or with the same tool are DIFFERENT.

            Respond with EXACTLY one word: SAME or DIFFERENT.

            Skill A: %s
            %s

            Skill B: %s
            %s""";

    private static final Pattern WORD = Pattern.compile("\\W+");
    private static final Pattern UNCHANGED = Pattern.compile("(?is)UNCHANGED\\b.*");

    private final ChatModel chatModel;
    private final SkillStore skillStore;
    private final OutsideContent outside;
    private final SkillContentGuard guard;
    private final SkillSimilarity similarity;

    @Inject
    public SkillDistiller(ChatModel chatModel, SkillStore skillStore, OutsideContent outside, SkillContentGuard guard,
            SkillSimilarity similarity) {
        this.chatModel = chatModel;
        this.skillStore = skillStore;
        this.outside = outside;
        this.guard = guard;
        this.similarity = similarity;
    }

    /** Distills the last turn of {@code messages}. */
    public Outcome distill(List<ChatMessage> messages) {
        try {
            String turn = LatestTurn.transcript(LatestTurn.messages(messages));
            boolean exposed = outside.sinceTheOwnerWrote(messages).isPresent();
            List<SkillInfo> known = skillStore.inventory();
            return switch (SkillVerdict.of(ask(JUDGE.formatted(list(known), turn)))) {
                case SkillVerdict.Nothing _ -> Outcome.NONE;
                case SkillVerdict.Unreadable _ -> Outcome.INVALID;
                case SkillVerdict.Improve(String name) -> find(name, known)
                        .map(skill -> improve(skill, turn, exposed)).orElse(Outcome.INVALID);
                case SkillVerdict.Create(Skill skill) -> find(skill.name(), known)
                        .map(existing -> improve(existing, turn, exposed))
                        .orElseGet(() -> create(skill, turn, exposed));
            };
        } catch (BulkheadException busy) {
            Log.info("Skipped skill distillation because the background model is busy");
            return Outcome.BUSY;
        } catch (Exception e) {
            Log.errorf(e, "Failed to distill skill from conversation");
            return Outcome.FAILED;
        }
    }

    /** Keeps a new skill, unless one that exists already covers it under another name. */
    private Outcome create(Skill skill, String turn, boolean exposed) {
        if (isRefused(skill)) {
            return Outcome.REFUSED;
        }
        Optional<SkillInfo> nearest;
        try {
            nearest = similarity.nearest(skill);
        } catch (RuntimeException e) {
            Log.warnf("Skill not distilled (%s): it could not be compared with the ones that exist: %s", skill.name(),
                    e.getMessage());
            return Outcome.UNVERIFIED;
        }
        if (nearest.isEmpty()) {
            return save(skill, exposed, Outcome.NEW);
        }
        Skill known = skillStore.get(nearest.get().name()).orElseThrow();
        return switch (compare(skill, known)) {
            case "SAME" -> {
                Outcome improved = improve(nearest.get(), turn, exposed);
                yield improved == Outcome.PROTECTED ? Outcome.DUPLICATE : improved;
            }
            case "DIFFERENT" -> save(skill, exposed, Outcome.NEW);
            default -> Outcome.UNVERIFIED;
        };
    }

    private String compare(Skill skill, Skill known) {
        String answer = ask(COMPARE.formatted(skill.description(), skill.body(), known.description(),
                known.body().substring(0, Math.min(known.body().length(), LatestTurn.MAX_CHARS))));
        return answer == null ? "" : WORD.matcher(answer).replaceAll("").toUpperCase(Locale.ROOT);
    }

    private Outcome improve(SkillInfo known, String turn, boolean exposed) {
        Skill skill = skillStore.get(known.name()).orElseThrow();
        if (isProtected(known, skill)) {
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
        if (isRefused(skill)) {
            return Outcome.REFUSED;
        }
        skillStore
                .learn(fromOutside ? new Skill(skill.name(), skill.description(), OutsideMarks.onSkill(skill.body())) : skill);
        Log.infof("Skill distilled (%s): %s", outcome.tag(), skill.name());
        return outcome;
    }

    private boolean isRefused(Skill skill) {
        Optional<String> refusal = guard.refusal(skill);
        refusal.ifPresent(reason -> Log.infof("Skill not distilled (%s): %s", skill.name(), reason));
        return refusal.isPresent();
    }

    /**
     * Whether a passive change would undo a choice of the owner (a pin), rewrite what the agent did not write (an
     * installed or bundled skill, or one from the owner's hand), or rewrite steps the model cannot read whole.
     */
    private static boolean isProtected(SkillInfo known, Skill skill) {
        return known.pinned() || !known.creator().isTheAgent() || skill.body().length() > LatestTurn.MAX_CHARS;
    }

    /** A skill by its name however it is written, also one that is archived. */
    private static Optional<SkillInfo> find(String kebab, List<SkillInfo> known) {
        return known.stream().filter(skill -> SkillVerdict.kebab(skill.name()).equals(kebab)).findFirst();
    }

    private static String list(List<SkillInfo> known) {
        String skills = known.stream().filter(skill -> skill.state() != SkillState.ARCHIVED)
                .map(skill -> "- " + skill.name() + ": " + skill.description()).collect(Collectors.joining("\n"));
        return skills.isEmpty() ? "(none)" : skills;
    }

    private String ask(String prompt) {
        return WorkloadContext.callAs(WorkloadContext.BATCH, () -> chatModel.chat(prompt));
    }
}
