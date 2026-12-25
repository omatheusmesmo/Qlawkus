package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;

class ContextBudgetTest {

    private static final String SMALL_RESULT = "Quarkus 3.33 is the current LTS.";

    @Test
    void theToolsOfferedCountTowardsTheEstimate() {
        ChatRequest bare = ChatRequest.builder().messages(UserMessage.from("hello")).build();
        ChatRequest withTools = ChatRequest.builder().messages(UserMessage.from("hello"))
                .toolSpecifications(tool("fetchPage", "x".repeat(3000))).build();

        assertTrue(ContextBudget.estimate(withTools) >= ContextBudget.estimate(bare) + 900,
                ContextBudget.estimate(bare) + " vs " + ContextBudget.estimate(withTools));
    }

    @Test
    void theParametersOfEachToolCountTowardsTheEstimate() {
        JsonObjectSchema.Builder wide = JsonObjectSchema.builder();
        for (int i = 0; i < 40; i++) {
            wide.addStringProperty("parameterNumber" + i, "A parameter the model has to read before calling the tool");
        }
        ChatRequest narrow = ChatRequest.builder().messages(UserMessage.from("hello"))
                .toolSpecifications(tool("search", "Search.")).build();
        ChatRequest broad = ChatRequest.builder().messages(UserMessage.from("hello"))
                .toolSpecifications(ToolSpecification.builder().name("search").description("Search.")
                        .parameters(wide.build()).build())
                .build();

        assertTrue(ContextBudget.estimate(broad) >= ContextBudget.estimate(narrow) + 500,
                ContextBudget.estimate(narrow) + " vs " + ContextBudget.estimate(broad));
    }

    @Test
    void partOfTheWindowIsKeptForTheAnswer() {
        ChatRequest open = ChatRequest.builder().messages(UserMessage.from("hello")).build();
        ChatRequest bounded = ChatRequest.builder().messages(UserMessage.from("hello")).maxOutputTokens(2000).build();

        assertEquals(8192 - 1024, ContextBudget.usable(open, 8192));
        assertEquals(8192 - 2000, ContextBudget.usable(bounded, 8192));
        assertEquals(4096 - 2048, ContextBudget.usable(
                ChatRequest.builder().messages(UserMessage.from("hello")).maxOutputTokens(100000).build(), 4096));
    }

    @Test
    void aRequestThatFitsIsSentUnchanged() {
        ChatRequest request = turn("y".repeat(2000));

        assertSame(request, ContextBudget.fit(request, ServedTier.FALLBACK, 8192));
    }

    @Test
    void theLargestToolResultIsCutUntilTheRequestFitsAndTheRestIsKept() {
        ChatRequest request = turn("z".repeat(60000));

        ChatRequest fitted = ContextBudget.fit(request, ServedTier.FALLBACK, 8192);

        assertTrue(ContextBudget.estimate(fitted) <= ContextBudget.usable(fitted, 8192),
                ContextBudget.estimate(fitted) + " > " + ContextBudget.usable(fitted, 8192));
        List<ChatMessage> messages = fitted.messages();
        assertEquals(request.messages().get(0), messages.get(0));
        assertEquals(request.messages().get(1), messages.get(1));
        assertEquals(SMALL_RESULT, ((ToolExecutionResultMessage) messages.get(3)).text());
        ToolExecutionResultMessage cut = (ToolExecutionResultMessage) messages.get(4);
        assertTrue(cut.text().startsWith("zzzz"), cut.text().substring(0, 20));
        assertTrue(cut.text().endsWith("zzzz"));
        assertTrue(cut.text().contains("cut to fit"), cut.text().substring(0, 40));
        assertEquals("page-2", cut.id());
        assertEquals("fetchPage", cut.toolName());
        assertEquals(request.toolSpecifications(), fitted.toolSpecifications());
    }

    @Test
    void aRequestWhoseInstructionsAloneDoNotFitIsRefusedWithTheNumbers() {
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from("s".repeat(40000)), UserMessage.from("go"))
                .build();

        ContextOverflowException refused = assertThrows(ContextOverflowException.class,
                () -> ContextBudget.fit(request, ServedTier.FALLBACK, 4096));

        assertEquals(ServedTier.FALLBACK, refused.tier());
        assertEquals(4096, refused.window());
        assertTrue(refused.needed() > 4096, String.valueOf(refused.needed()));
        assertTrue(refused.getMessage().contains("fallback") && refused.getMessage().contains("4096"),
                refused.getMessage());
    }

    private static ChatRequest turn(String bigResult) {
        ToolExecutionRequest first = ToolExecutionRequest.builder().id("page-1").name("fetchPage")
                .arguments("{\"url\":\"https://quarkus.io\"}").build();
        ToolExecutionRequest second = ToolExecutionRequest.builder().id("page-2").name("fetchPage")
                .arguments("{\"url\":\"https://docs.langchain4j.dev\"}").build();
        return ChatRequest.builder()
                .messages(SystemMessage.from("You are a crew worker."),
                        UserMessage.from("Summarize the two release pages."),
                        AiMessage.from(List.of(first, second)),
                        ToolExecutionResultMessage.from(first, SMALL_RESULT),
                        ToolExecutionResultMessage.from(second, bigResult))
                .toolSpecifications(tool("fetchPage", "Fetch one web page and return its text."))
                .build();
    }

    private static ToolSpecification tool(String name, String description) {
        return ToolSpecification.builder().name(name).description(description)
                .parameters(JsonObjectSchema.builder().addStringProperty("url").required("url").build())
                .build();
    }
}
