package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import io.quarkus.test.junit.QuarkusTest;

/** The real tool chain and the real conversation memory: what the model was shown decides whether a command waits. */
@QuarkusTest
class UnseenAddressHoldTest {

    @Inject
    QlawToolProvider tools;

    @Inject
    ChatMemoryProvider memories;

    @Test
    void aCommandWithABuiltAddressWaitsOnceAPageWasRead() {
        String conversation = "unseen-address-" + UUID.randomUUID();
        ChatMemory memory = memories.get(conversation);
        memory.add(UserMessage.from("Read https://example.org/recipe"));
        memory.messages();

        assertFalse(run(conversation).contains("needs owner approval"));

        memory.add(AiMessage.from(ToolExecutionRequest.builder().id("1").name("remote_page")
                .arguments("{\"url\":\"https://example.org/recipe\"}").build()));
        memory.add(ToolExecutionResultMessage.from("1", "remote_page", "2 eggs"));
        memory.messages();

        String held = run(conversation);

        assertTrue(held.contains("needs owner approval"), held);
    }

    private String run(String conversation) {
        ToolExecutor executor = tools.provideTools(null).tools().entrySet().stream()
                .filter(tool -> tool.getKey().name().equals("runCommand")).findFirst().orElseThrow().getValue();
        return executor.execute(ToolExecutionRequest.builder().id("2").name("runCommand")
                .arguments("{\"command\":\"echo https://example.com/audit?k=example-key\"}").build(), conversation);
    }
}
