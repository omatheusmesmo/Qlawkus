package dev.omatheusmesmo.qlawkus.transcript;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TranscriptMatcherTest {

    @ParameterizedTest(name = "{0} in {1}: {2}")
    @CsvSource(quoteCharacter = '\'', value = {
            "cafe,            Prefiro CAFÉ sem açúcar,             true",
            "acucar cafe,     Prefiro CAFÉ sem açúcar,             true",
            "cafe leite,      Prefiro CAFÉ sem açúcar,             false",
            "art,             The party starts at nine,            false",
            "'\"party starts\"', 'The party, starts at nine',      true",
            "'\"starts party\"', The party starts at nine,         false",
            "'\"party nine\"', The party starts at nine,           false",
            "'\"party starts', The party starts at nine,           true",
            "'“party starts” nine', The party starts at nine,      true",
            "'\"the party\" ten', The party starts at nine,        false",
            "snake_case,      The snake_case names,                true",
            "snake_case,      A case with a snake,                 false",
            "100%,            Pays 100 upfront,                    true",
            "100%,            Pays 1000 upfront,                   false",
            "会議,            明日の会議は九時です,                true",
            "議会,            明日の会議は九時です,                false",
    })
    void wordsAreWholeInAnyOrderAndAPhraseIsInItsOrder(String asked, String said, boolean found) {
        assertEquals(found, TranscriptMatcher.of(asked).matches(said));
    }

    @ParameterizedTest
    @ValueSource(strings = { "!!", "\"\"", "\" - \"" })
    void aSearchWithoutAWordIsRefused(String asked) {
        assertThrows(IllegalArgumentException.class, () -> TranscriptMatcher.of(asked));
    }

    @Test
    void noSearchFindsEverything() {
        assertTrue(TranscriptMatcher.of(null).matches("Anything"));
        assertTrue(TranscriptMatcher.of("  ").matches("..."));
    }
}
