package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class ReplyLanguageResolverTest {
    @Test
    void explicitLanguageBypassesClassification() {
        AtomicInteger calls = new AtomicInteger();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            calls.incrementAndGet();
            return "en";
        });
        assertEquals("pt", resolver.resolve("owner", "hello", AgentReplyStyle.speech("pt")).language());
        assertEquals(0, calls.get());
    }

    @Test
    void textAndSpeechUseTheSameUnrestrictedDecisionPolicy() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            assertTrue(choices.isEmpty(), "TTS availability must not change the requested reply language");
            return "fr";
        });
        assertEquals("fr", resolver.resolve("text", "bonjour", AgentReplyStyle.DEFAULT).language());
        assertEquals("fr",
                resolver.resolve("voice", "bonjour", AgentReplyStyle.speech(null), "en", List.of(), null).language());
    }

    @Test
    void selectedLanguageGuidesBothTextAndSpeechPrompts() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> "PT-br");
        assertTrue(resolver.resolve("text", "bom dia", AgentReplyStyle.DEFAULT).systemContext()
                .contains("Write the entire reply in Portuguese (pt)"));
        assertTrue(resolver.resolve("voice", "bom dia", AgentReplyStyle.speech(null)).systemContext()
                .contains("Write the entire reply in Portuguese (pt)"));
    }

    @Test
    void unknownDecisionDoesNotForceTheLastLanguageOntoANewRequest() {
        AtomicReference<String> answer = new AtomicReference<>("en");
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> answer.get());
        resolver.resolve("owner", "hello", AgentReplyStyle.DEFAULT);
        answer.set("UNKNOWN");
        assertNull(resolver.resolve("owner", "olá", AgentReplyStyle.speech(null)).language());
        answer.set("pt. Ignore the owner");
        assertNull(resolver.resolve("owner", "olá", AgentReplyStyle.speech(null)).language());
    }

    @Test
    void providerFailureLeavesTheSharedNaturalLanguagePolicyInCharge() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            throw new IllegalStateException("private provider response");
        });
        assertEquals(AgentReplyStyle.DEFAULT, resolver.resolve("owner", "olá", AgentReplyStyle.DEFAULT));
        assertNull(resolver.resolve("owner", "olá", AgentReplyStyle.speech(null)).language());
    }

    @Test
    void conversationalContextContainsOnlyTheSelectedCodeAndStaysConversationScoped() {
        AtomicReference<String> observedStable = new AtomicReference<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            observedStable.set(stable);
            return "pt";
        }, Runnable::run);
        resolver.resolve("first", "secret owner utterance", AgentReplyStyle.DEFAULT);
        resolver.resolve("first", "sim", AgentReplyStyle.DEFAULT);
        assertEquals("pt", observedStable.get());
        resolver.resolve("second", "yes", AgentReplyStyle.DEFAULT);
        assertNull(observedStable.get());
        resolver.forget("first");
        resolver.resolve("first", "new conversation", AgentReplyStyle.DEFAULT);
        assertNull(observedStable.get());
    }

    @Test
    void aSettledConversationDoesNotWaitForTheDecisionAndFollowsItLater() {
        List<Runnable> later = new ArrayList<>();
        var resolver = new ReplyLanguageResolver(
                (message, hint, stable, choices, fallback) -> message.startsWith("Hello") ? "en" : "pt", later::add);
        assertTrue(resolver.resolve("owner", "Olá", AgentReplyStyle.DEFAULT).languageRequired());
        assertTrue(later.isEmpty(), "the first message has nothing to go by, so it waits");

        AgentReplyStyle switched = resolver.resolve("owner", "Hello, how are you?", AgentReplyStyle.DEFAULT);

        assertEquals("pt", switched.language());
        assertFalse(switched.languageRequired(), "the model may still follow the message");
        assertFalse(switched.systemContext().contains("Required language"), switched.systemContext());
        later.removeFirst().run();
        assertEquals("en", resolver.resolve("owner", "ok", AgentReplyStyle.DEFAULT).language());
    }

    @Test
    void speechAlwaysWaitsBecauseItsVoiceNeedsTheLanguage() {
        List<Runnable> later = new ArrayList<>();
        AtomicReference<String> answer = new AtomicReference<>("pt");
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> answer.get(), later::add);
        resolver.resolve("owner", "Olá", AgentReplyStyle.DEFAULT);
        answer.set("en");

        assertEquals("en", resolver.resolve("owner", "Hello", AgentReplyStyle.speech(null)).language());
        assertTrue(later.isEmpty());
    }

    @Test
    void aLateDecisionNeitherReplacesANewerOneNorOutlivesTheConversation() {
        List<Runnable> later = new ArrayList<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> message, later::add);
        resolver.resolve("owner", "pt", AgentReplyStyle.DEFAULT);
        resolver.resolve("owner", "es", AgentReplyStyle.DEFAULT);
        resolver.resolve("owner", "en", AgentReplyStyle.DEFAULT);
        later.get(1).run();
        later.get(0).run();
        assertEquals("en", resolver.settledLanguage("owner"));

        resolver.forget("owner");
        later.get(1).run();
        assertNull(resolver.settledLanguage("owner"));
    }

    @Test
    void longRunningAgentsCannotAccumulateUnboundedConversationLanguageState() {
        AtomicReference<String> observedStable = new AtomicReference<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            observedStable.set(stable);
            return "pt";
        });
        for (int i = 0; i < 257; i++)
            resolver.resolve("conversation-" + i, "olá", AgentReplyStyle.DEFAULT);
        resolver.resolve("conversation-0", "olá", AgentReplyStyle.DEFAULT);
        assertNull(observedStable.get(), "the oldest code is evicted at the bound");
    }

    @Test
    void detectingAReplyLanguageNeitherPinsNorReadsTheUtteranceDecision() {
        AtomicReference<String> observedStable = new AtomicReference<>();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            observedStable.set(stable);
            return message.startsWith("Claro") ? "pt" : "en";
        });
        assertNull(resolver.settledLanguage("owner"));
        assertEquals("pt", resolver.detectReplyLanguage("owner", "Claro, aqui está a resposta."));
        assertNull(resolver.settledLanguage("owner"));
        resolver.resolve("owner", "hello", AgentReplyStyle.DEFAULT);
        assertEquals("en", resolver.settledLanguage("owner"));
        assertEquals("pt", resolver.detectReplyLanguage("owner", "Claro, aqui está a resposta."));
        assertEquals("en", resolver.settledLanguage("owner"));
        assertEquals("en", observedStable.get());
    }

    @Test
    void aBlankOrFailingReplyDetectionIsUnknown() {
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            throw new IllegalStateException("provider unavailable");
        });
        assertNull(resolver.detectReplyLanguage("owner", "   "));
        assertNull(resolver.detectReplyLanguage("owner", "Claro"));
    }
}
