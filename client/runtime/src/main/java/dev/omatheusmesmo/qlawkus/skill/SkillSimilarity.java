package dev.omatheusmesmo.qlawkus.skill;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.CosineSimilarity;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;

/**
 * Finds the skill a new one may repeat under another name, and the ones that may repeat each other. It only nominates: how
 * close two wordings of one procedure are depends on the embedding model, and two different procedures on one topic can be
 * closer than that. Whoever asks has to decide. The vectors stay in memory and are computed again when the text of a skill
 * changes.
 */
@ApplicationScoped
public class SkillSimilarity {

    private static final int BODY_CHARS = 1_500;
    private static final int BATCH = 32;

    private final EmbeddingModel model;
    private final SkillStore skills;
    private final SkillsConfig config;
    private final Map<String, Vector> vectors = new HashMap<>();

    @Inject
    public SkillSimilarity(EmbeddingModel model, SkillStore skills, SkillsConfig config) {
        this.model = model;
        this.skills = skills;
        this.config = config;
    }

    /**
     * The skill closest to {@code candidate}, when it is close enough to be worth a question. An archived one is never
     * nominated. Fails when the embedding model does.
     */
    public synchronized Optional<SkillInfo> nearest(Skill candidate) {
        if (!config.similarity().enabled()) {
            return Optional.empty();
        }
        Map<SkillInfo, String> texts = texts();
        vectors.keySet().retainAll(texts.keySet().stream().map(SkillInfo::name).toList());
        if (texts.isEmpty()) {
            return Optional.empty();
        }
        Embedding wanted = model.embed(text(candidate)).content();
        embedMissing(texts, wanted.dimension());
        return texts.keySet().stream()
                .map(skill -> new Match(skill, CosineSimilarity.between(wanted, vectors.get(skill.name()).embedding())))
                .filter(match -> match.score() >= config.similarity().threshold())
                .max(Comparator.comparingDouble(Match::score))
                .map(Match::skill);
    }

    /** Two skills whose texts are close. */
    public record Pair(String one, String other, double score) {

        public boolean has(String name) {
            return one.equals(name) || other.equals(name);
        }

        /** The one of the two that is not {@code name}. */
        public String besides(String name) {
            return one.equals(name) ? other : one;
        }
    }

    /**
     * The pairs among the {@code eligible} skills that are close enough to be worth a question, the closest first. Fails
     * when the embedding model does.
     */
    public synchronized List<Pair> pairs(Predicate<SkillInfo> eligible) {
        if (!config.similarity().enabled()) {
            return List.of();
        }
        Map<SkillInfo, String> texts = texts();
        vectors.keySet().retainAll(texts.keySet().stream().map(SkillInfo::name).toList());
        texts.keySet().removeIf(eligible.negate());
        if (texts.size() < 2) {
            return List.of();
        }
        embedMissing(texts, model.embed(texts.values().iterator().next()).content().dimension());
        List<String> names = texts.keySet().stream().map(SkillInfo::name).toList();
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            for (int j = i + 1; j < names.size(); j++) {
                double score = CosineSimilarity.between(vectors.get(names.get(i)).embedding(),
                        vectors.get(names.get(j)).embedding());
                if (score >= config.similarity().threshold()) {
                    pairs.add(new Pair(names.get(i), names.get(j), score));
                }
            }
        }
        pairs.sort(Comparator.comparingDouble(Pair::score).reversed());
        return pairs;
    }

    private Map<SkillInfo, String> texts() {
        Map<SkillInfo, String> texts = new LinkedHashMap<>();
        for (SkillInfo info : skills.inventory()) {
            if (info.state() != SkillState.ARCHIVED) {
                skills.get(info.name()).ifPresent(skill -> texts.put(info, text(skill)));
            }
        }
        return texts;
    }

    /** A vector of another size comes from the fallback model and cannot be compared, so it is computed again too. */
    private void embedMissing(Map<SkillInfo, String> texts, int dimension) {
        List<Map.Entry<SkillInfo, String>> missing = new ArrayList<>(texts.entrySet());
        missing.removeIf(entry -> vectors.get(entry.getKey().name()) instanceof Vector(String text, Embedding embedding)
                && text.equals(entry.getValue()) && embedding.dimension() == dimension);
        for (int from = 0; from < missing.size(); from += BATCH) {
            var batch = missing.subList(from, Math.min(from + BATCH, missing.size()));
            List<Embedding> embedded = model.embedAll(batch.stream().map(entry -> TextSegment.from(entry.getValue())).toList())
                    .content();
            for (int i = 0; i < batch.size(); i++) {
                vectors.put(batch.get(i).getKey().name(), new Vector(batch.get(i).getValue(), embedded.get(i)));
            }
        }
    }

    private static String text(Skill skill) {
        String body = skill.body();
        return skill.name().replace('-', ' ') + "\n" + skill.description() + "\n"
                + body.substring(0, Math.min(body.length(), BODY_CHARS));
    }

    private record Vector(String text, Embedding embedding) {
    }

    private record Match(SkillInfo skill, double score) {
    }
}
