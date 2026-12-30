package dev.omatheusmesmo.qlawkus.cognition;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.SkillMerges.Original;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillContentGuard;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.logging.Log;

/**
 * Asks the model which of some skills that look alike are one procedure, and proposes a skill that replaces those. It
 * changes none of them: that waits until the owner accepts the proposal, see {@link SkillMerges}.
 */
@ApplicationScoped
class SkillMerger {

    private static final String MERGE = """
            The skills (how-to procedures) of an agent below look alike. Decide which of the others are the same kind of
            task as skill 1, even with other input, words, order of steps or destination, so that one skill would serve
            both. Two different things done in the same place or with the same tool are not the same kind of task.

            If no other is, respond with exactly: NONE

            Otherwise write the one skill that replaces skill 1 and those. Keep every step and detail that holds in any of
            them, stay as general as they are, and write a placeholder such as <channel> for whatever changes from one time
            to the next. Use EXACTLY this format:

            SAME: <the numbers of the others that are the same kind of task as skill 1, such as 2, 4>
            NAME: <short-kebab-case-name, not one of the names below>
            DESCRIPTION: <one concise line>
            ---
            <the procedure as ordered Markdown steps>

            %s""";

    private static final Pattern NONE = Pattern.compile("(?is)NONE\\b.*");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,3}");

    private final ChatModel chatModel;
    private final SkillStore skills;
    private final SkillMerges merges;
    private final SkillContentGuard guard;

    @Inject
    SkillMerger(ChatModel chatModel, SkillStore skills, SkillMerges merges, SkillContentGuard guard) {
        this.chatModel = chatModel;
        this.skills = skills;
        this.merges = merges;
        this.guard = guard;
    }

    /** Proposes one skill for the first of {@code group} and those that are the same. Returns whether it did. */
    boolean merge(List<Skill> group) {
        String answer = WorkloadContext.callAs(WorkloadContext.BATCH, () -> chatModel.chat(MERGE.formatted(list(group))));
        if (answer == null || answer.isBlank()) {
            return false;
        }
        if (NONE.matcher(answer.strip()).matches()) {
            tellApart(group, Set.of());
            return false;
        }
        SkillText text = SkillText.of(answer);
        Set<Integer> same = numbers(text);
        Optional<Skill> merged = merged(text);
        if (same.isEmpty() || !IntStream.rangeClosed(2, group.size()).boxed().toList().containsAll(same)
                || merged.isEmpty()) {
            Log.info("Skills not merged: the answer of the model cannot be read");
            return false;
        }
        tellApart(group, same);
        List<Skill> originals = new ArrayList<>(List.of(group.getFirst()));
        same.forEach(number -> originals.add(group.get(number - 1)));
        return propose(merged.get(), originals);
    }

    private boolean propose(Skill merged, List<Skill> originals) {
        List<Original> replaced = originals.stream().map(Original::of).toList();
        if (skills.inventory().stream().anyMatch(known -> SkillVerdict.kebab(known.name()).equals(merged.name()))) {
            Log.infof("Skills not merged: there is a skill called %s", merged.name());
            return false;
        }
        Optional<String> refusal = guard.refusal(merged);
        if (refusal.isPresent()) {
            Log.infof("Skills not merged (%s): %s", merged.name(), refusal.get());
            merges.decline(merged.name(), replaced);
            return false;
        }
        boolean fromOutside = originals.stream().anyMatch(original -> OutsideMarks.isIn(original.body()));
        skills.learn(fromOutside ? new Skill(merged.name(), merged.description(), OutsideMarks.onSkill(merged.body()))
                : merged);
        SkillInfo proposal = skills.inventory().stream().filter(known -> known.name().equals(merged.name())).findFirst()
                .orElseThrow();
        merges.propose(proposal.name(), proposal.createdAt(), replaced);
        Log.infof("Skill proposed in place of %d others: %s", replaced.size(), merged.name());
        return true;
    }

    private void tellApart(List<Skill> group, Set<Integer> same) {
        String first = SkillMerges.hashOf(group.getFirst());
        for (int number = 2; number <= group.size(); number++) {
            if (!same.contains(number)) {
                merges.answeredDifferent(first, SkillMerges.hashOf(group.get(number - 1)));
            }
        }
    }

    private static Set<Integer> numbers(SkillText text) {
        return NUMBER.matcher(text.header("SAME").orElse("")).results().map(MatchResult::group).map(Integer::valueOf)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Optional<Skill> merged(SkillText text) {
        Optional<String> name = text.header("NAME").map(SkillVerdict::kebab).filter(kebab -> !kebab.isEmpty());
        Optional<String> description = text.header("DESCRIPTION");
        return name.isEmpty() || description.isEmpty() || text.steps().isEmpty() ? Optional.empty()
                : Optional.of(new Skill(name.get(), description.get(), text.steps()));
    }

    private static String list(List<Skill> group) {
        return IntStream.range(0, group.size()).mapToObj(i -> "Skill " + (i + 1) + ": " + group.get(i).name() + " ("
                + group.get(i).description() + ")\n" + group.get(i).body().strip()).collect(Collectors.joining("\n\n"));
    }
}
