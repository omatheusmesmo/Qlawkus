package dev.omatheusmesmo.qlawkus.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.StartupWork;
import io.quarkus.arc.DefaultBean;
import opennlp.tools.langdetect.LanguageDetector;
import opennlp.tools.langdetect.LanguageDetectorME;
import opennlp.tools.langdetect.LanguageDetectorModel;

/**
 * Apache OpenNLP's language detector, in the process.
 *
 * <p>
 * A wrong answer makes the agent reply in a language the owner did not write in, and no answer only leaves the choice
 * to the model that reads the message. So it answers only when it is sure. What it is sure of is how far the first
 * language is from the others: with 183 of them, the probability of the right one alone is always small. Quoted text,
 * code and pasted output are left out, and when the words at either end are in another language, such as an error in
 * English after a request in Portuguese, the message settles nothing.
 *
 * <p>
 * The first message starts loading the model, and nothing waits for it.
 */
@DefaultBean
@ApplicationScoped
public class LocalWrittenLanguage implements WrittenLanguage {

    public static final String MODEL = "langdetect-183.bin";

    private static final double SURE_WITH_NOTHING_BEFORE = 1.15;
    private static final double SURE = 1.05;
    private static final double OVER_THE_PREVIOUS = 1.25;
    private static final int WORDS_AT_AN_END = 3;

    /** The others are so rare that a short message takes them for a common one far more often than it is in them. */
    private static final Map<String, String> CONSIDERED = Stream.concat(
            Stream.of("en", "pt", "es", "fr", "de", "it", "nl", "pl", "cs", "ro", "hu", "sv", "da", "nb", "fi", "tr", "ru",
                    "uk", "el", "bg", "sr", "hr", "ar", "he", "fa", "hi", "bn", "ur", "ta", "te", "th", "vi", "id", "ja",
                    "ko", "ca").map(code -> Map.entry(Locale.of(code).getISO3Language(), code)),
            Stream.of(Map.entry("cmn", "zh"))).collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));

    private static final Pattern NOT_THE_OWNERS_WORDS = Pattern.compile("(?s)```.*?```|`[^`]*+`|\"[^\"]*+\"|“[^”]*+”"
            + "|(?<!\\p{L})'[^']*+'(?!\\p{L})|https?://\\S++|\\S*[/\\\\_=]\\S*|\\S+\\.\\p{L}{1,5}\\b|\\S*\\d\\S*");
    private static final Pattern AFTER_A_COLON = Pattern.compile("(?s):\\s.*");

    private final StartupWork work;
    private final AtomicBoolean asked = new AtomicBoolean();
    private volatile LanguageDetectorModel detectorModel;

    private record Guess(String language, double probability) {
    }

    @Inject
    public LocalWrittenLanguage(StartupWork work) {
        this.work = work;
    }

    @Override
    public Optional<String> of(String message, String previous) {
        LanguageDetectorModel loaded = detectorModel;
        if (loaded == null) {
            if (asked.compareAndSet(false, true)) {
                work.start("language-detector", this::load);
            }
            return Optional.empty();
        }
        String words = ownersWords(message);
        if (words.isEmpty()) {
            return Optional.empty();
        }
        LanguageDetector detector = new LanguageDetectorME(loaded);
        List<Guess> guesses = guesses(detector, words);
        String first = guesses.getFirst().language();
        String before = previous != null && CONSIDERED.containsValue(previous) ? previous : null;
        return sure(guesses, before) && bothEndsAgree(detector, words, first, before) ? Optional.of(first) : Optional.empty();
    }

    @Override
    public Optional<String> likely(String message) {
        LanguageDetectorModel loaded = detectorModel;
        String words = ownersWords(message);
        return loaded == null || words.isEmpty() ? Optional.empty()
                : Optional.of(guesses(new LanguageDetectorME(loaded), words).getFirst().language());
    }

    private static String ownersWords(String message) {
        return AFTER_A_COLON.matcher(NOT_THE_OWNERS_WORDS.matcher(message).replaceAll(" ")).replaceFirst("").strip();
    }

    void load() {
        try (InputStream file = LocalWrittenLanguage.class.getResourceAsStream("/" + MODEL)) {
            if (file == null) {
                throw new IOException(MODEL + " is not on the classpath");
            }
            detectorModel = new LanguageDetectorModel(file);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static boolean sure(List<Guess> guesses, String previous) {
        double first = guesses.getFirst().probability();
        double overTheSecond = first / guesses.get(1).probability();
        if (previous == null) {
            return overTheSecond >= SURE_WITH_NOTHING_BEFORE;
        }
        return guesses.getFirst().language().equals(previous)
                || overTheSecond >= SURE && first / probability(guesses, previous) >= OVER_THE_PREVIOUS;
    }

    private static boolean bothEndsAgree(LanguageDetector detector, String text, String language, String previous) {
        String[] words = text.split("\\s+");
        if (words.length < 2 * WORDS_AT_AN_END || language.equals(previous)) {
            return true;
        }
        return Stream.of(Arrays.copyOf(words, WORDS_AT_AN_END),
                Arrays.copyOfRange(words, words.length - WORDS_AT_AN_END, words.length))
                .map(end -> guesses(detector, String.join(" ", end)).getFirst().language())
                .allMatch(end -> previous == null ? end.equals(language) : !end.equals(previous));
    }

    private static List<Guess> guesses(LanguageDetector detector, String text) {
        return Arrays.stream(detector.predictLanguages(text))
                .filter(guess -> CONSIDERED.containsKey(guess.getLang()))
                .map(guess -> new Guess(CONSIDERED.get(guess.getLang()), guess.getConfidence()))
                .toList();
    }

    private static double probability(List<Guess> guesses, String language) {
        return guesses.stream().filter(guess -> guess.language().equals(language)).findFirst().orElseThrow().probability();
    }
}
