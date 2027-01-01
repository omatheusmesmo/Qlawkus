package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import jakarta.enterprise.event.Event;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import dev.omatheusmesmo.qlawkus.redaction.RedactionFailedException;
import dev.omatheusmesmo.qlawkus.tool.shell.ProjectVerifications;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.TestProjectVerifications;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;
import io.quarkiverse.langchain4j.runtime.aiservice.ChatEvent;
import io.smallrye.mutiny.Multi;

class ProjectVerificationReplyTest {

    private static final String LINE = "Not verified: files in demo changed and `make test` has not run "
            + "since the last change.";

    @TempDir
    Path root;

    private final TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(),
            TestRedactors.withNoConfiguredSecrets());

    @Test
    void theRunnerReplyOfAMessagingOrCrewTurnSaysTheEditWasNotVerified() {
        String worker = ConversationId.crew("0123456789abcdef", "fetch");
        for (String conversation : new String[] { "qlawkus-shared", worker }) {
            QlawkusAgent agent = mock(QlawkusAgent.class);
            when(agent.chat(anyString(), anyString(), anyString())).thenAnswer(call -> {
                edit(conversation);
                return "All done.";
            });

            assertEquals("All done.\n\n" + LINE, runner(agent).chat(conversation, "change it"));
        }
    }

    @Test
    void aRunnerTurnThatChangedNothingHasNoLine() {
        QlawkusAgent agent = mock(QlawkusAgent.class);
        when(agent.chat(anyString(), anyString(), anyString())).thenReturn("All done.");

        assertEquals("All done.", runner(agent).chat("qlawkus-shared", "look at it"));
    }

    @Test
    void theStreamedReplyEndsWithTheLine() {
        AgentService service = mock(AgentService.class);
        when(service.chatEvents(anyString(), anyString())).thenAnswer(ignored -> {
            edit("streamed");
            return Multi.createFrom().items((ChatEvent) new ChatEvent.PartialResponseEvent("All done."));
        });

        assertEquals("All done.\n\n" + LINE, streamed(service, "qlawkus-shared"));
    }

    @Test
    void aStreamedTurnWhoseModelFailedStillSaysIt() {
        AgentService service = mock(AgentService.class);
        when(service.chatEvents(anyString(), anyString())).thenAnswer(ignored -> {
            edit("failed");
            RedactionFailedException refused = mock(RedactionFailedException.class);
            when(refused.getMessage()).thenReturn("refused");
            return Multi.createFrom().failure(refused);
        });

        assertTrue(streamed(service, "qlawkus-shared").endsWith(LINE));
    }

    @Test
    void theFilesAreNotReadOnTheThreadOfTheModelClient() {
        AtomicReference<String> endedOn = new AtomicReference<>();
        AgentService service = mock(AgentService.class);
        Multi<ChatEvent> reply = Multi.createFrom().emitter(emitter -> Thread.ofPlatform().name("model-client").start(() -> {
            edit("callback");
            emitter.emit(new ChatEvent.PartialResponseEvent("All done."));
            emitter.complete();
        }));
        when(service.chatEvents(anyString(), anyString())).thenReturn(reply);

        stream(service).stream("qlawkus-shared", "change it").onItem()
                .invoke(event -> {
                    if (event instanceof AgentEvent.Text text && text.chunk().contains(LINE)) {
                        endedOn.set(Thread.currentThread().getName());
                    }
                }).collect().asList().await().atMost(Duration.ofSeconds(10));

        assertNotNull(endedOn.get());
        assertNotEquals("model-client", endedOn.get());
    }

    private String streamed(AgentService service, String conversation) {
        return stream(service).stream(conversation, "change it").collect().asList().await()
                .atMost(Duration.ofSeconds(10))
                .stream().filter(AgentEvent.Text.class::isInstance).map(event -> ((AgentEvent.Text) event).chunk())
                .collect(Collectors.joining());
    }

    private AgentStream stream(AgentService service) {
        Event<ToolActivityEvent> activity = mock(Event.class);
        return new AgentStream(service, activity, mock(SecretRedactor.class),
                new AgentDeliveryContext(), mock(StreamedToolContext.class), languages(),
                mock(ConversationLifecycle.class), ledgers, new TurnRegistry(),
                new VerificationNotice(ledgers, true, projects()), new ConversationTurnGate());
    }

    private ProjectVerifications projects() {
        return TestProjectVerifications.of(root, "demo", "make test");
    }

    private AgentRunner runner(QlawkusAgent agent) {
        SoulEngine soul = mock(SoulEngine.class);
        when(soul.getSystemMessage(anyString())).thenReturn(Optional.empty());
        return new AgentRunner(agent, soul, mock(AgentDeliveryContext.class), mock(SecretRedactor.class), languages(),
                mock(ConversationLifecycle.class), ledgers, new VerificationNotice(ledgers, true, projects()));
    }

    private static ReplyLanguageResolver languages() {
        return new ReplyLanguageResolver(new PromptReplyLanguageDecision(null, null, null),
                (message, previous) -> Optional.empty());
    }

    private void edit(String content) {
        try {
            Path project = Files.createDirectories(root.resolve("demo"));
            Files.writeString(project.resolve("source-" + content.hashCode()), content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
