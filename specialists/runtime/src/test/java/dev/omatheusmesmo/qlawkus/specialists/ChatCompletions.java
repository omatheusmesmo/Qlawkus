package dev.omatheusmesmo.qlawkus.specialists;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.internal.JsonSchemaElementUtils;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls an OpenAI compatible chat completions endpoint with optional tool definitions. The client on the class path,
 * the one of Quarkus, resolves its credentials through the container, and there is none in this test.
 */
record ChatCompletions(String baseUrl, String key, String model, Duration timeout) implements ChatModel {

    private static final ObjectMapper JSON = JsonMapper.shared();

    @Override
    public ChatResponse doChat(ChatRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("max_tokens", request.maxOutputTokens());
        payload.put("messages", request.messages().stream().map(ChatCompletions::toWireMessage).toList());
        if (request.toolSpecifications() != null && !request.toolSpecifications().isEmpty()) {
            payload.put("tools", request.toolSpecifications().stream().map(ChatCompletions::toWireTool).toList());
        }
        String body = JSON.writeValueAsString(payload);
        try (HttpClient client = HttpClient.newHttpClient()) {
            var answer = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions")).timeout(timeout)
                    .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .POST(BodyPublishers.ofString(body)).build(), BodyHandlers.ofString());
            if (answer.statusCode() != 200) {
                System.out.println("role-provider status " + answer.statusCode());
                throw new IOException("The provider answered " + answer.statusCode());
            }
            return response(JSON.readTree(answer.body()));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(stopped);
        }
    }

    @Override
    public String toString() {
        return model + " at " + baseUrl;
    }

    private static Map<String, Object> toWireMessage(ChatMessage message) {
        return switch (message) {
            case SystemMessage system -> Map.of("role", "system", "content", system.text());
            case UserMessage user -> Map.of("role", "user", "content", user.singleText());
            case ToolExecutionResultMessage result -> Map.of("role", "tool", "tool_call_id", result.id(),
                    "content", result.text());
            case AiMessage ai -> {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("role", "assistant");
                entry.put("content", ai.text() == null ? "" : ai.text());
                if (ai.hasToolExecutionRequests()) {
                    entry.put("tool_calls", ai.toolExecutionRequests().stream()
                            .map(call -> Map.of("id", call.id(), "type", "function",
                                    "function", Map.of("name", call.name(),
                                            "arguments", call.arguments() == null ? "{}" : call.arguments())))
                            .toList());
                }
                yield entry;
            }
            default -> throw new IllegalArgumentException("Unsupported message type: " + message.type());
        };
    }

    private static Map<String, Object> toWireTool(ToolSpecification tool) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", tool.name());
        function.put("description", tool.description());
        if (tool.parameters() != null) {
            function.put("parameters", JsonSchemaElementUtils.toMap(tool.parameters()));
        }
        return Map.of("type", "function", "function", function);
    }

    private static ChatResponse response(JsonNode answer) {
        JsonNode usage = answer.path("usage");
        JsonNode choice = answer.at("/choices/0");
        JsonNode message = choice.path("message");
        JsonNode toolCalls = message.path("tool_calls");
        AiMessage ai;
        if (toolCalls.isArray() && !toolCalls.isEmpty()) {
            List<ToolExecutionRequest> requests = new ArrayList<>();
            for (JsonNode call : toolCalls) {
                requests.add(ToolExecutionRequest.builder()
                        .id(call.path("id").asString(""))
                        .name(call.at("/function/name").asString(""))
                        .arguments(call.at("/function/arguments").asString("{}"))
                        .build());
            }
            ai = AiMessage.from(message.path("content").asString(""), requests);
        } else {
            ai = AiMessage.from(message.path("content").asString(""));
        }
        return ChatResponse.builder().aiMessage(ai)
                .finishReason("length".equals(choice.path("finish_reason").asString("")) ? FinishReason.LENGTH
                        : FinishReason.STOP)
                .tokenUsage(new TokenUsage(usage.path("prompt_tokens").asInt(0), usage.path("completion_tokens").asInt(0)))
                .build();
    }
}
