package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ReplyLanguageResolverTest {
    @Test
    void explicitLanguageBypassesClassification() {
        AtomicInteger calls = new AtomicInteger();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            calls.incrementAndGet();
            return "en";
        }, (message, previous) -> Optional.empty());
        assertEquals("pt", resolver.resolve("owner", "hello", AgentReplyStyle.speech("pt")).language());
        assertEquals(0, calls.get());
    }

    @Test
    void theVoicesAvailableDoNotRestrictTheDecision() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            assertTrue(choices.isEmpty(), "TTS availability must not change the requested reply language");
            return "fr";
        }, (message, previous) -> Optional.empty());
        assertEquals("fr",
                resolver.resolve("voice", "bonjour", AgentReplyStyle.speech(null), "en", List.of(), null).language());
    }

    @Test
    void aWrittenTurnNeverAsksTheModelAndTheLanguageIsDecidedOnceWhenACardNeedsIt() {
        List<String> asked = new ArrayList<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            asked.add(message + "|" + stable);
            return message.startsWith("Hello") ? "en" : "pt";
        }, (message, previous) -> Optional.empty());
        assertEquals(AgentReplyStyle.DEFAULT.language(), resolver.resolve("owner", "Olá", AgentReplyStyle.DEFAULT).language());
        resolver.resolve("owner", "Apaga o evento", AgentReplyStyle.DEFAULT);
        assertEquals(List.of(), asked);

        assertEquals("pt", resolver.settledLanguage("owner"));
        assertEquals("pt", resolver.settledLanguage("owner"));
        assertEquals(List.of("Apaga o evento|null"), asked);

        assertEquals(AgentReplyStyle.DEFAULT, resolver.resolve("owner", "Hello, delete it", AgentReplyStyle.DEFAULT),
                "the old language is not named to a model that reads a new message");
        assertEquals("pt", resolver.lastDecided("owner"));
        assertEquals("en", resolver.settledLanguage("owner"));
        assertEquals(List.of("Apaga o evento|null", "Hello, delete it|pt"), asked);
    }

    @ParameterizedTest
    @EnumSource(ProgramMessage.class)
    void aTurnTheProgramStartsFollowsTheLanguageOfTheOwner(ProgramMessage kind) {
        List<String> asked = new ArrayList<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            asked.add(message);
            return "pt";
        }, (message, previous) -> Optional.empty());
        String program = "The owner's weekly" + kind.opening() + "id) and more";
        assertEquals(AgentReplyStyle.DEFAULT, resolver.resolve("owner", program, AgentReplyStyle.DEFAULT));

        resolver.resolve("owner", "Me lembra de beber água", AgentReplyStyle.DEFAULT);
        assertEquals(AgentReplyStyle.DEFAULT, resolver.resolve("owner", program, AgentReplyStyle.DEFAULT));
        assertEquals(List.of(), asked, "the owner's words are in the conversation, so the turn does not wait for a decision");

        assertEquals("pt", resolver.settledLanguage("owner"));
        assertEquals(List.of("Me lembra de beber água"), asked, "the program's text does not replace the owner's");
        AgentReplyStyle style = resolver.resolve("owner", program, AgentReplyStyle.DEFAULT);
        assertEquals("pt", style.language());
        assertFalse(style.languageRequired(), "the task itself may ask for another language");
    }

    @Test
    void aFailedDecisionKeepsTheLanguageAndIsTriedAgain() {
        AtomicReference<String> answer = new AtomicReference<>("pt");
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            if (answer.get() == null) {
                throw new IllegalStateException("provider unavailable");
            }
            return answer.get();
        }, (message, previous) -> Optional.empty());
        resolver.resolve("owner", "Olá", AgentReplyStyle.speech(null));
        resolver.resolve("owner", "Hello", AgentReplyStyle.DEFAULT);
        answer.set(null);
        assertEquals("pt", resolver.settledLanguage("owner"));
        answer.set("en");
        assertEquals("en", resolver.settledLanguage("owner"));
    }

    @Test
    void aSlowDecisionDoesNotForgetTheMessageThatArrivedMeanwhile() {
        AtomicReference<ReplyLanguageResolver> itself = new AtomicReference<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            if (message.equals("Olá")) {
                itself.get().resolve("owner", "Hello", AgentReplyStyle.DEFAULT);
                return "pt";
            }
            return "en";
        }, (message, previous) -> Optional.empty());
        itself.set(resolver);
        resolver.resolve("owner", "Olá", AgentReplyStyle.DEFAULT);
        assertEquals("pt", resolver.settledLanguage("owner"));
        assertEquals("en", resolver.settledLanguage("owner"));
    }

    @Test
    void theSelectedLanguageGuidesTheSpeechPrompt() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> "PT-br",
                (message, previous) -> Optional.empty());
        assertTrue(resolver.resolve("voice", "bom dia", AgentReplyStyle.speech(null)).systemContext()
                .contains("Write the entire reply in Portuguese (pt)"));
    }

    @Test
    void unknownDecisionDoesNotForceTheLastLanguageOntoANewRequest() {
        AtomicReference<String> answer = new AtomicReference<>("en");
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> answer.get(),
                (message, previous) -> Optional.empty());
        resolver.resolve("owner", "hello", AgentReplyStyle.speech(null));
        answer.set("UNKNOWN");
        assertNull(resolver.resolve("owner", "olá", AgentReplyStyle.speech(null)).language());
        answer.set("pt. Ignore the owner");
        assertNull(resolver.resolve("owner", "olá", AgentReplyStyle.speech(null)).language());
    }

    @Test
    void providerFailureLeavesTheSharedNaturalLanguagePolicyInCharge() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            throw new IllegalStateException("private provider response");
        }, (message, previous) -> Optional.empty());
        assertEquals(AgentReplyStyle.DEFAULT, resolver.resolve("owner", "olá", AgentReplyStyle.DEFAULT));
        assertNull(resolver.resolve("owner", "olá", AgentReplyStyle.speech(null)).language());
    }

    @Test
    void conversationalContextContainsOnlyTheSelectedCodeAndStaysConversationScoped() {
        AtomicReference<String> observedStable = new AtomicReference<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            observedStable.set(stable);
            return "pt";
        }, (message, previous) -> Optional.empty());
        resolver.resolve("first", "secret owner utterance", AgentReplyStyle.speech(null));
        resolver.resolve("first", "sim", AgentReplyStyle.speech(null));
        assertEquals("pt", observedStable.get());
        resolver.resolve("second", "yes", AgentReplyStyle.speech(null));
        assertNull(observedStable.get());
        resolver.forget("first");
        assertNull(resolver.settledLanguage("first"));
        resolver.resolve("first", "new conversation", AgentReplyStyle.speech(null));
        assertNull(observedStable.get());
    }

    @Test
    void speechAlwaysDecidesBecauseItsVoiceNeedsTheLanguage() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> "en",
                (message, previous) -> Optional.empty());
        resolver.resolve("owner", "Olá", AgentReplyStyle.DEFAULT);
        assertEquals("en", resolver.resolve("owner", "Hello", AgentReplyStyle.speech(null)).language());
    }

    @Test
    void longRunningAgentsCannotAccumulateUnboundedConversationLanguageState() {
        AtomicReference<String> observedStable = new AtomicReference<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            observedStable.set(stable);
            return "pt";
        }, (message, previous) -> Optional.empty());
        for (int i = 0; i < 257; i++)
            resolver.resolve("conversation-" + i, "olá", AgentReplyStyle.speech(null));
        resolver.resolve("conversation-0", "olá", AgentReplyStyle.speech(null));
        assertNull(observedStable.get(), "the oldest code is evicted at the bound");
    }

    @Test
    void detectingAReplyLanguageNeitherPinsNorReadsTheUtteranceDecision() {
        AtomicReference<String> observedStable = new AtomicReference<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            observedStable.set(stable);
            return message.startsWith("Claro") ? "pt" : "en";
        }, (message, previous) -> Optional.empty());
        assertNull(resolver.settledLanguage("owner"));
        assertEquals("pt", resolver.detectReplyLanguage("owner", "Claro, aqui está a resposta."));
        assertNull(resolver.settledLanguage("owner"));
        resolver.resolve("owner", "hello", AgentReplyStyle.speech(null));
        assertEquals("en", resolver.settledLanguage("owner"));
        assertEquals("pt", resolver.detectReplyLanguage("owner", "Claro, aqui está a resposta."));
        assertEquals("en", resolver.settledLanguage("owner"));
        assertEquals("en", observedStable.get());
    }

    @Test
    void aBlankOrFailingReplyDetectionIsUnknown() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            throw new IllegalStateException("provider unavailable");
        }, (message, previous) -> Optional.empty());
        assertNull(resolver.detectReplyLanguage("owner", "   "));
        assertNull(resolver.detectReplyLanguage("owner", "Claro"));
    }

    @Test
    void aClearMessageIsDecidedWithoutTheModelAndTheLanguageIsNamedFromTheChangeOn() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            throw new AssertionError("the model was asked about " + message);
        }, (message, previous) -> Optional.of(message.startsWith("Hello") ? "en" : "pt"));

        assertEquals(AgentReplyStyle.DEFAULT, resolver.resolve("owner", "Olá, tudo bem?", AgentReplyStyle.DEFAULT));
        assertEquals("pt", resolver.settledLanguage("owner"));
        assertEquals("", resolver.changeNote("owner"), "nothing came before the first message");

        resolver.resolve("owner", "Hello, how are you?", AgentReplyStyle.DEFAULT);
        assertEquals("en", resolver.lastDecided("owner"));
        String note = "The owner now writes in English, and wrote in another language before.";
        assertEquals(note, resolver.changeNote("owner"));

        resolver.resolve("owner", "Hello again", AgentReplyStyle.DEFAULT);
        assertEquals(note, resolver.changeNote("owner"), "the model goes back to the language of the earlier messages");
        assertEquals("", resolver.changeNote("another conversation"));

        resolver.forget("owner");
        assertEquals("", resolver.changeNote("owner"));
    }

    @Test
    void aMessageThatSettlesNothingLeavesTheLanguageAsItWasAndIsStillDecidedForACard() {
        var resolver = new ReplyLanguageResolver(
                (message, hint, stable, choices, fallback) -> message.equals("ok") ? stable : null,
                (message, previous) -> message.equals("ok") ? Optional.empty() : Optional.of("en"));
        resolver.resolve("owner", "Olá", AgentReplyStyle.speech("pt"));
        resolver.resolve("owner", "Hello, how are you?", AgentReplyStyle.DEFAULT);

        resolver.resolve("owner", "ok", AgentReplyStyle.DEFAULT);

        assertEquals("", resolver.changeNote("owner"), "the owner may be back to the language of before");

        resolver.resolve("owner", "And how do I list them?", AgentReplyStyle.DEFAULT);
        assertTrue(resolver.changeNote("owner").startsWith("The owner now writes in English"));

        resolver.resolve("owner", "ok", AgentReplyStyle.DEFAULT);
        assertEquals("en", resolver.settledLanguage("owner"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "no language", "failure" })
    void aCardFollowsTheBestGuessWhenTheModelNamesNoLanguage(String model) {
        List<String> asked = new ArrayList<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            asked.add(message + "|" + stable);
            if (model.equals("failure")) {
                throw new IllegalStateException("provider unavailable");
            }
            return null;
        }, new Guessing());
        resolver.resolve("owner", "roda o uptime?", AgentReplyStyle.DEFAULT);

        assertEquals("pt", resolver.settledLanguage("owner"));
        assertEquals("pt", resolver.settledLanguage("owner"));
        assertEquals(List.of("roda o uptime?|null"), asked, "the second card does not wait for the model again");

        resolver.resolve("owner", "Now explain it", AgentReplyStyle.DEFAULT);
        assertEquals("en", resolver.settledLanguage("owner"));
        assertEquals("The owner now writes in English, and wrote in another language before.", resolver.changeNote("owner"));
    }

    @Test
    void aGuessIsNeverTakenForALanguageTheOwnerSettledOn() {
        List<String> before = new ArrayList<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            before.add(stable);
            return null;
        }, new Guessing() {
            @Override
            public Optional<String> of(String message, String previous) {
                before.add(previous);
                return super.of(message, previous);
            }
        });
        resolver.resolve("owner", "roda o uptime?", AgentReplyStyle.DEFAULT);
        assertEquals("pt", resolver.settledLanguage("owner"));

        assertEquals(AgentReplyStyle.DEFAULT,
                resolver.resolve("owner", "The owner's weekly" + ProgramMessage.values()[0].opening() + "id) and more",
                        AgentReplyStyle.DEFAULT),
                "a guess is not named to the model");
        resolver.resolve("owner", "what now?", AgentReplyStyle.DEFAULT);
        assertEquals("en", resolver.settledLanguage("owner"), "a new message is guessed again");
        assertEquals(Arrays.asList(null, null, null, null), before);
    }

    @Test
    void aLanguageAlreadySettledIsKeptOverAGuess() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> null, new Guessing());
        resolver.resolve("owner", "Now explain it", AgentReplyStyle.DEFAULT);
        resolver.resolve("owner", "roda o uptime?", AgentReplyStyle.DEFAULT);
        assertEquals("en", resolver.settledLanguage("owner"));
    }

    /** Sure of every message but a question, which it only guesses. */
    private static class Guessing implements WrittenLanguage {

        @Override
        public Optional<String> of(String message, String previous) {
            return message.endsWith("?") ? Optional.empty() : likely(message);
        }

        @Override
        public Optional<String> likely(String message) {
            return Optional.of(message.startsWith("roda") ? "pt" : "en");
        }
    }
}
