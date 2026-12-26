package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.segment.TextSegment;

class FactsByWordsTest {

    private static List<String> chosen(String question, int limit, List<String> newestFirst) {
        return FactsByWords.choose(question, newestFirst.stream().map(TextSegment::from).toList(), limit).stream()
                .map(TextSegment::text).toList();
    }

    @Test
    void theFactThatSharesTheRarestWordComesBeforeNewerOnes() {
        assertEquals(List.of("User's dentist is in room 34", "User likes tea"),
                chosen("Which room is my dentist in?", 2,
                        List.of("User likes tea", "User is in Lisbon this week", "User's dentist is in room 34")));
    }

    @Test
    void oneRareWordOutweighsSeveralThatMostFactsHave() {
        List<String> facts = Stream.concat(IntStream.range(0, 5).mapToObj(i -> "User is the owner of thing " + i),
                Stream.of("Dentist: room 34")).toList();

        assertEquals("Dentist: room 34", chosen("where is the office of my dentist?", 2, facts).getFirst());
    }

    @Test
    void accentsAndCaseDoNotHideAMatch() {
        assertEquals("Usuário toma o remédio às 8h",
                chosen("QUAL REMEDIO EU TOMO?", 2, List.of("User likes tea", "Usuário toma o remédio às 8h")).getFirst());
    }

    @Test
    void halfOfTheRoomIsKeptForTheNewestFacts() {
        List<String> facts = Stream.concat(Stream.of("User moved to Porto", "User likes tea"),
                IntStream.range(0, 10).mapToObj(i -> "User keeps backup number " + i)).toList();

        List<String> chosen = chosen("where is my backup?", 4, facts);

        assertEquals(List.of("User keeps backup number 0", "User keeps backup number 1", "User moved to Porto",
                "User likes tea"), chosen);
    }

    @Test
    void aQuestionWithNoSharedWordGetsTheNewestFacts() {
        assertEquals(List.of("User likes tea", "User is in Lisbon"),
                chosen("Hello!", 2, List.of("User likes tea", "User is in Lisbon", "User has a cat")));
    }

    @Test
    void fewerFactsThanTheLimitAreAllChosenOnce() {
        assertEquals(List.of("User has a cat", "User likes tea"),
                chosen("how is my cat?", 20, List.of("User likes tea", "User has a cat")));
    }
}
