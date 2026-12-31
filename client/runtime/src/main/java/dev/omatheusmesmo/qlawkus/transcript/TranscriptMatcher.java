package dev.omatheusmesmo.qlawkus.transcript;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import dev.omatheusmesmo.qlawkus.store.FactListing;

/**
 * Finds whole words in what was said, whatever the case, the accents or the punctuation. Every word of the search has to
 * be there, in any order, and the words between quotes one after the other. In a script that writes no space between
 * words, each sign is a word.
 */
final class TranscriptMatcher {

    private static final String UNSPACED = "\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsThai}";
    private static final Pattern WORD = Pattern.compile(
            "[" + UNSPACED + "&&[\\p{L}\\p{N}]]|[\\p{L}\\p{N}&&[^" + UNSPACED + "]]+");
    private static final Pattern TERM = Pattern.compile("[\"\u201c\u201d]([^\"\u201c\u201d]*)|([^\\s\"\u201c\u201d]+)");

    private final List<String> phrases;

    private TranscriptMatcher(List<String> phrases) {
        this.phrases = phrases;
    }

    /**
     * @param asked what to look for, or nothing to find every message
     * @throws IllegalArgumentException when there is a search without a word in it
     */
    static TranscriptMatcher of(String asked) {
        if (asked == null || asked.isBlank()) {
            return new TranscriptMatcher(List.of());
        }
        List<String> phrases = new ArrayList<>();
        TERM.matcher(asked).results()
                .map(term -> words(term.group(1) == null ? term.group(2) : term.group(1)))
                .filter(phrase -> !phrase.isBlank()).forEach(phrases::add);
        if (phrases.isEmpty()) {
            throw new IllegalArgumentException("The search text needs a letter or a digit");
        }
        return new TranscriptMatcher(List.copyOf(phrases));
    }

    boolean matches(String said) {
        if (phrases.isEmpty()) {
            return true;
        }
        String words = words(said);
        return phrases.stream().allMatch(words::contains);
    }

    /** The words with a space around each, so that a phrase is found only where words begin and end. */
    private static String words(String text) {
        return WORD.matcher(FactListing.plain(text)).results().map(MatchResult::group)
                .collect(Collectors.joining(" ", " ", " "));
    }
}
