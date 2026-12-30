package dev.omatheusmesmo.qlawkus.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Answers;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;

/** Which skill is nominated, over the real store on files and vectors that follow the words of a text. */
class SkillSimilarityTest {

    private static final Skill DIGEST = new Skill("post-digest", "Schedule a digest", "1. Schedule the digest");
    private static final Skill NEWS = new Skill("daily-news", "Schedule the news", "1. Schedule the digest");

    @TempDir
    Path root;

    private final List<String> embedded = new ArrayList<>();
    private int dimension = 3;
    private SkillsConfig config;
    private SkillStore skills;
    private SkillSimilarity similarity;

    @BeforeEach
    void setUp() {
        config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.roots()).thenReturn(List.of(root.toString()));
        when(config.similarity().enabled()).thenReturn(true);
        when(config.similarity().threshold()).thenReturn(0.65);
        skills = new MarkdownSkillStore(config, new BundledSkills(List.of()));
        similarity = new SkillSimilarity(new WordVectors(), skills, config);
    }

    @Test
    void theClosestSkillIsNominatedWhateverItsNameIs() {
        skills.save(DIGEST, SkillCreator.AGENT);
        skills.save(new Skill("sort-inbox", "Sort the inbox", "1. Read the inbox"), SkillCreator.AGENT);
        skills.save(new Skill("mixed", "Schedule the inbox digest", "1. Read it"), SkillCreator.AGENT);

        assertEquals(Optional.of("post-digest"), nearest(NEWS));
        assertEquals(Optional.empty(), nearest(new Skill("review-code", "Review code", "1. Review the code")));
    }

    @Test
    void aProposalIsNominatedAndAnArchivedOrDeletedSkillIsNot() {
        skills.learn(DIGEST);
        assertEquals(Optional.of("post-digest"), nearest(NEWS));

        skills.accept("post-digest");
        skills.sweepLifecycle(0, 0);
        assertEquals(Optional.empty(), nearest(NEWS));

        skills.delete("post-digest");
        assertEquals(Optional.empty(), nearest(NEWS));
    }

    @Test
    void aSkillIsEmbeddedAgainOnlyWhenItsTextChanges() {
        skills.save(DIGEST, SkillCreator.AGENT);
        nearest(NEWS);
        embedded.clear();
        nearest(NEWS);
        assertEquals(1, embedded.size(), "only the new one");

        skills.save(new Skill(DIGEST.name(), "Sort the inbox", "1. Read the inbox"), SkillCreator.AGENT);
        assertEquals(Optional.empty(), nearest(NEWS));
    }

    @Test
    void vectorsOfAnotherModelAreComputedAgain() {
        skills.save(DIGEST, SkillCreator.AGENT);
        nearest(NEWS);
        dimension = 4;

        assertEquals(Optional.of("post-digest"), nearest(NEWS));
    }

    @Test
    void moreSkillsThanOneRequestHoldsAreAllCompared() {
        IntStream.range(0, 70).forEach(i -> skills.save(new Skill("sort-inbox-" + i, "Sort the inbox", "1. Read"),
                SkillCreator.AGENT));
        skills.save(new Skill("z-digest", DIGEST.description(), DIGEST.body()), SkillCreator.AGENT);

        assertEquals(Optional.of("z-digest"), nearest(NEWS));
        assertEquals(72, embedded.size());
    }

    @Test
    void aModelThatFailsIsNotReadAsNoMatchAndSwitchedOffNothingIsAsked() {
        skills.save(DIGEST, SkillCreator.AGENT);
        dimension = 0;
        assertThrows(IllegalStateException.class, () -> nearest(NEWS));

        when(config.similarity().enabled()).thenReturn(false);
        assertEquals(Optional.empty(), nearest(NEWS));
        assertTrue(embedded.isEmpty());
    }

    @Test
    void theClosestPairComesFirstAndOnlyEligibleSkillsArePaired() {
        skills.save(DIGEST, SkillCreator.AGENT);
        skills.save(NEWS, SkillCreator.AGENT);
        skills.save(new Skill("mixed", "Schedule the inbox digest", "1. Read it"), SkillCreator.AGENT);
        skills.save(new Skill("review-code", "Review code", "1. Review the code"), SkillCreator.AGENT);

        List<SkillSimilarity.Pair> pairs = similarity.pairs(skill -> true);

        assertEquals(3, pairs.size());
        assertTrue(pairs.getFirst().has("post-digest") && pairs.getFirst().has("daily-news"), pairs.toString());
        assertEquals("daily-news", pairs.getFirst().besides("post-digest"));
        assertEquals(List.of("mixed"), similarity.pairs(skill -> !skill.name().equals("post-digest")).stream()
                .map(pair -> pair.besides("daily-news")).toList());
        embedded.clear();
        assertEquals(List.of(), similarity.pairs(skill -> skill.name().equals("mixed")));
        assertTrue(embedded.isEmpty(), "one skill has nothing to be compared with");
        when(config.similarity().enabled()).thenReturn(false);
        assertEquals(List.of(), similarity.pairs(skill -> true));
    }

    private Optional<String> nearest(Skill skill) {
        return similarity.nearest(skill).map(SkillInfo::name);
    }

    /** One number for each word that matters, so two texts are close when they share those words. */
    private class WordVectors implements EmbeddingModel {

        private static final List<String> WORDS = List.of("digest", "inbox", "code");

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            if (dimension == 0) {
                throw new IllegalStateException("no embedding model");
            }
            assertTrue(segments.size() <= 32, "providers limit how many texts one request holds");
            return Response.from(segments.stream().map(segment -> {
                embedded.add(segment.text());
                float[] vector = new float[dimension];
                for (int i = 0; i < WORDS.size(); i++) {
                    vector[i] = segment.text().toLowerCase().split(WORDS.get(i), -1).length - 1 + 0.01f;
                }
                return Embedding.from(vector);
            }).toList());
        }
    }
}
