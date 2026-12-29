package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.omatheusmesmo.qlawkus.ops.StartupWork;

class LocalWrittenLanguageTest {

    private static final LocalWrittenLanguage LANGUAGE = new LocalWrittenLanguage(new StartupWork());

    @BeforeAll
    static void load() {
        LANGUAGE.load();
    }

    @ParameterizedTest(name = "after {0}, \"{2}\" is {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '^', value = {
            "pt | en | Thanks! And what is a volume?",
            "pt | en | ok now explain networks",
            "pt | en | Can you summarize all of that?",
            "pt | en | Now run 'df -h' and tell me if the disk is full.",
            "en | pt | valeu! e o que é um volume?",
            "en | pt | roda 'df -h' e me diz se o disco está cheio",
            "en | en | what does isso means: o servidor caiu porque o disco encheu",
            "pt | es | ejecuta 'df -h' y dime si el disco está lleno",
            "en | fr | et un volume, c'est quoi ?",
            "pt | pt | agora me explica o que é um volume",
            "en | en | never mind, what is a registry?",
            "   | pt | roda os testes de novo e me diz o que falhou",
            "   | en | remind me tomorrow at 9 to call the bank",
            "ja | en | Can you summarize all of that?",
            "gl | en | Can you summarize all of that?" })
    void aMessageThatIsClearlyInOneLanguageSettlesIt(String previous, String language, String message) {
        assertEquals(Optional.of(language), LANGUAGE.of(message, previous));
    }

    @ParameterizedTest(name = "after {0}, \"{1}\" is no change")
    @CsvSource(delimiter = '|', quoteCharacter = '^', value = {
            "pt | ok",
            "en | bom dia",
            "pt | git status",
            "pt | roda git status",
            "en | https://example.com/a",
            "pt | o que quer dizer the build failed because the disk is full?",
            "pt | The build failed because the disk is full. o que eu faço?",
            "pt | cria um commit com a mensagem add retry to the http client",
            "pt | explica esse erro: No space left on device while writing the output file",
            "   | o que quer dizer the build failed because the disk is full?",
            "   | ok" })
    void aMessageThatCouldBeInTwoChangesNothing(String previous, String message) {
        assertEquals(previous, LANGUAGE.of(message, previous).orElse(previous));
    }

    @ParameterizedTest(name = "\"{1}\" is likely {0}")
    @CsvSource(delimiter = '|', quoteCharacter = '^', value = {
            "pt | roda o comando 'uptime' e me explica o resultado",
            "en | run it again please" })
    void aFirstMessageThatIsNotClearStillHasABestGuess(String language, String message) {
        assertEquals(Optional.empty(), LANGUAGE.of(message, null));
        assertEquals(Optional.of(language), LANGUAGE.likely(message));
    }

    @Test
    void thereIsNoGuessWithoutTheOwnersWordsOrTheModel() {
        assertEquals(Optional.empty(), LANGUAGE.likely("https://example.com/a"));
        assertEquals(Optional.empty(), new LocalWrittenLanguage(new StartupWork()).likely("apaga o evento de amanhã"));
    }

    @Test
    void theFirstMessageDoesNotWaitForTheModelToLoad() {
        CompletableFuture<Runnable> loading = new CompletableFuture<>();
        LocalWrittenLanguage fresh = new LocalWrittenLanguage(new StartupWork() {
            @Override
            public synchronized void start(String name, Runnable work) {
                loading.complete(work);
            }
        });

        assertEquals(Optional.empty(), fresh.of("Can you summarize all of that?", "pt"));
        loading.join().run();
        assertEquals(Optional.of("en"), fresh.of("Can you summarize all of that?", "pt"));
    }
}
