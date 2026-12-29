package dev.omatheusmesmo.qlawkus.redaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ContentType;
import dev.langchain4j.data.message.CustomMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;

class HiddenRequestTest {

    private static final String EMAIL = "a@example.com";

    @Test
    void aRequestWithNothingToHideIsTheSameInstance() {
        ChatRequest request = request(SystemMessage.from("Be brief"), UserMessage.from("hi"));

        assertSame(request, hide(request));
    }

    @Test
    void everyTextOfEveryMessageIsSearchedAndTheRestIsKept() {
        ImageContent image = ImageContent.from("aGk=", "image/png");
        ToolExecutionRequest call = ToolExecutionRequest.builder().id(EMAIL).name("find").arguments("{}").build();
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from("s " + EMAIL),
                        UserMessage.builder().name(EMAIL).contents(List.of(TextContent.from("u " + EMAIL), image))
                                .attributes(Map.of("kept", 1)).build(),
                        AiMessage.builder().text("a " + EMAIL).thinking("t " + EMAIL).toolExecutionRequests(List.of(call))
                                .attributes(Map.of("kept", 2)).build(),
                        ToolExecutionResultMessage.builder().id(EMAIL).toolName("find").text("r " + EMAIL).isError(true)
                                .build())
                .modelName("m").temperature(0.7)
                .toolSpecifications(ToolSpecification.builder().name("find").description("d").build())
                .build();

        ChatRequest hidden = hide(request);

        assertEquals("s [EMAIL]", ((SystemMessage) hidden.messages().get(0)).text());
        UserMessage user = (UserMessage) hidden.messages().get(1);
        assertEquals("[EMAIL]", user.name());
        assertEquals(List.of(TextContent.from("u [EMAIL]"), image), user.contents());
        assertEquals(Map.of("kept", 1), user.attributes());
        AiMessage answer = (AiMessage) hidden.messages().get(2);
        assertEquals("a [EMAIL]", answer.text());
        assertEquals("t [EMAIL]", answer.thinking());
        assertEquals(List.of(call), answer.toolExecutionRequests(), "the id links the call to its result");
        assertEquals(Map.of("kept", 2), answer.attributes());
        ToolExecutionResultMessage result = (ToolExecutionResultMessage) hidden.messages().get(3);
        assertEquals("r [EMAIL]", result.text());
        assertEquals(EMAIL, result.id());
        assertTrue(result.isError());
        assertEquals(request.parameters(), hidden.parameters());
    }

    @Test
    void argumentsStayJson() {
        assertEquals("{\"id\":\"[CARD]\",\"[EMAIL]\":[1,\"[EMAIL]\"]}",
                arguments("{\"id\":4111111111111111,\"a@example.com\":[1,\"a@example.com\"]}"));
        assertEquals("not json [EMAIL]", arguments("not json a@example.com"));
        String untouched = "{ \"amount\": 0.70 }";
        assertEquals(untouched, arguments(untouched));
    }

    @Test
    void aKindOfMessageItDoesNotKnowIsRefusedAndNotSent() {
        Content unknown = () -> ContentType.TEXT;

        for (ChatMessage message : List.of(CustomMessage.from(Map.of("text", EMAIL)), UserMessage.from(unknown))) {
            RedactionFailedException refused = assertThrows(RedactionFailedException.class, () -> hide(request(message)));
            assertFalse(refused.getMessage().contains(EMAIL), refused.getMessage());
        }
    }

    private static String arguments(String arguments) {
        ToolExecutionRequest call = ToolExecutionRequest.builder().id("1").name("t").arguments(arguments).build();
        AiMessage hidden = (AiMessage) hide(request(UserMessage.from(EMAIL), AiMessage.from(call))).messages().getLast();
        return hidden.toolExecutionRequests().getFirst().arguments();
    }

    private static ChatRequest request(ChatMessage... messages) {
        return ChatRequest.builder().messages(messages).build();
    }

    private static ChatRequest hide(ChatRequest request) {
        RedactionSession session = new RedactionSession(List.of(Detectors.CARD, Detectors.EMAIL), Duration.ofSeconds(5),
                (detector, value) -> "[" + detector + "]");
        return HiddenRequest.of(request, session, true).request();
    }
}
