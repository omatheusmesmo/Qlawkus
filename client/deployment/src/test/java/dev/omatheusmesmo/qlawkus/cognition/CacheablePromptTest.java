package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import dev.omatheusmesmo.qlawkus.agent.AgentReplyStyle;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pins what a provider can cache between two turns. A prompt cache matches a prefix byte for byte, so a value that
 * moves ahead of a stable section makes every turn pay full price for that section again, and nothing else fails.
 */
@QuarkusTest
@ConnectWireMock
class CacheablePromptTest {

    private static final Instant FIRST_TURN = Instant.parse("2026-01-05T10:00:00Z");
    private static final Instant SECOND_TURN = Instant.parse("2026-02-17T21:43:09Z");
    private static final String TIME = "Right now it is **";
    private static final String SKILL = "cacheable-prompt-skill";

    /** From what never changes to what changes on every turn. */
    private static final List<String> SECTIONS = List.of(
            "# ",
            "## Acting",
            "## Current Date & Time",
            "## Workspace",
            "## Voice Replies",
            "## Your Owner",
            "## Skills",
            "## Current State",
            "## Current Mood",
            "## Earlier in this conversation",
            "## Required language for this reply");

    @Inject
    SoulEngine soulEngine;

    @Inject
    CurrentTime time;

    @Inject
    AgentService agent;

    @Inject
    SessionStore sessions;

    @Inject
    SkillStore skills;

    @Inject
    UserProfileStore profiles;

    @Inject
    FactStore facts;

    WireMock wiremock;

    @BeforeEach
    void everySectionHasContent() {
        UserProfile profile = profiles.load() == null ? new UserProfile() : profiles.load();
        profile.rename("Ada Cachetest");
        profiles.save(profile);
        skills.save(new Skill(SKILL, "Keep the prefix stable", "do it"));
    }

    @AfterEach
    void restore() {
        skills.delete(SKILL);
        clock(Clock.systemUTC());
    }

    @Test
    void sectionsRunFromStableToVolatile() {
        String conversation = "cacheable-order-" + UUID.randomUUID();
        Instant now = Instant.now();
        sessions.save(new Session(conversation, SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, null,
                "Plan: schema first.", now, now, now, now, null, null, List.of()));

        String prompt = promptAt(FIRST_TURN, conversation, "pt");

        int previous = -1;
        for (String section : SECTIONS) {
            int at = section.equals("# ") ? prompt.indexOf(section) : prompt.indexOf("\n" + section + "\n");
            assertTrue(at > previous, section + " is missing or sits ahead of a more stable section in:\n" + prompt);
            previous = at;
        }
        assertEquals(-1, prompt.indexOf(TIME), "the time changes on every request, so it is not in:\n" + prompt);
    }

    @Test
    void anotherTimeAndReplyLanguageKeepEverythingUpToTheTurnSections() {
        String first = promptAt(FIRST_TURN, "cacheable-turns", "pt");
        String second = promptAt(SECOND_TURN, "cacheable-turns", "en");

        assertEquals(first.indexOf("Write the entire reply in ") + "Write the entire reply in ".length(),
                commonPrefix(first, second).length());
    }

    @Test
    void consecutiveTurnsSendTheSameToolsAndTheSamePromptAndOnlyTheLastMessageHoldsTheTime() throws InterruptedException {
        String id = UUID.randomUUID().toString();
        String conversation = "cacheable-wire-" + id;
        String firstMessage = "[first-" + id + "] what is on my list";
        String secondMessage = "[second-" + id + "] and what comes after that";
        String fact = "Owner keeps the list " + id;
        stubs();

        agent.chatSync(conversation, firstMessage);
        facts.store(fact, Map.of("source", "remember-tool"));
        Thread.sleep(1_100);
        agent.chatSync(conversation, secondMessage);

        JsonNode first = turnRequest(firstMessage);
        JsonNode second = turnRequest(secondMessage);
        assertFalse(lastMessage(first).contains(fact));
        assertTrue(lastMessage(second).contains(fact), "the second turn recalls something the first did not");
        assertTrue(lastMessage(first).contains(TIME), lastMessage(first));
        assertTrue(lastMessage(second).contains(TIME), lastMessage(second));
        assertNotEquals(timeOf(first), timeOf(second), "the clock moved between the turns");
        assertEquals(systemMessage(first), systemMessage(second));
        assertFalse(second.path("messages").path(1).toString().contains("<turn-context>"),
                "the first turn is sent again as it was stored:\n" + second);
        assertFalse(first.path("tools").isEmpty());
        assertEquals(first.path("tools").toString(), second.path("tools").toString());
    }

    private String promptAt(Instant instant, String conversation, String language) {
        clock(Clock.fixed(instant, ZoneOffset.UTC));
        AgentTurn turn = AgentTurn.open(conversation, "rest", false,
                new AgentReplyStyle(AgentReplyStyle.Format.TEXT, language));
        try (AgentTurn.Binding ignored = turn.bind()) {
            return soulEngine.getSystemMessage(conversation).orElseThrow();
        } finally {
            turn.close("ok");
        }
    }

    /** By reflection because the test and the bean live in different class loaders, so package access is refused. */
    private void clock(Clock clock) {
        try {
            Field field = CurrentTime.class.getDeclaredField("clock");
            field.setAccessible(true);
            field.set(ClientProxy.unwrap(time), clock);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The request that opened the turn of {@code message}: the only one that carries it last and has a persona. */
    private JsonNode turnRequest(String message) {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                        .withRequestBody(WireMock.containing(message))).stream()
                .map(LoggedRequest::getBodyAsString)
                .map(body -> JsonMapper.shared().readTree(body))
                .filter(body -> systemMessage(body).contains("## Acting") && lastMessage(body).contains(message))
                .findFirst().orElseThrow();
    }

    private static String systemMessage(JsonNode request) {
        return request.path("messages").path(0).path("content").asString("");
    }

    private static String lastMessage(JsonNode request) {
        JsonNode messages = request.path("messages");
        return messages.path(messages.size() - 1).path("content").asString("");
    }

    private static String timeOf(JsonNode request) {
        String message = lastMessage(request);
        int at = message.indexOf(TIME);
        return message.substring(at, message.indexOf('\n', at));
    }

    private static String commonPrefix(String first, String second) {
        int length = 0;
        while (length < Math.min(first.length(), second.length()) && first.charAt(length) == second.charAt(length)) {
            length++;
        }
        return first.substring(0, length);
    }

    private void stubs() {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).willReturn(WireMock.okJson(
                "{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-01-05T10:00:01Z\",\"message\":{\"role\":\"assistant\","
                        + "\"content\":\"en\"},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":9,"
                        + "\"eval_count\":4}")));
    }

    private static String vector(int size) {
        return "[" + "0.01,".repeat(size - 1) + "0.01]";
    }
}
