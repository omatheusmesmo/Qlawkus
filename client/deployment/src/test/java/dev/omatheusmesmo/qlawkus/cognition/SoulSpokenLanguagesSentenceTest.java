package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

class SoulSpokenLanguagesSentenceTest {

    @Test
    void listsTheCodesInOrderAndTheDefaultWhenTheLanguageHasNoVoice() {
        String sentence = SoulEngine.spokenLanguagesSentence(Set.of("ja", "de", "pt", "en"), "en");

        assertTrue(sentence.startsWith(" A voice exists for these language codes: de, en, ja, pt."), sentence);
        assertTrue(sentence.contains("if that language is not in the list, pass en."), sentence);
    }

    @Test
    void leavesTheVoiceSectionUnchangedWithoutAProvider() {
        assertEquals("", SoulEngine.spokenLanguagesSentence(Set.of(), "en"));
    }
}
