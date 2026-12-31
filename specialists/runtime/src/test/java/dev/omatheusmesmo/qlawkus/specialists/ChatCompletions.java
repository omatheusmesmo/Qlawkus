package dev.omatheusmesmo.qlawkus.specialists;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * One system message and one user message to an OpenAI compatible provider. The client on the class path, the one of
 * Quarkus, resolves its credentials through the container, and there is none in this test.
 */
record ChatCompletions(String baseUrl, String key, String model, Duration timeout) implements ChatModel {

    private static final ObjectMapper JSON = JsonMapper.shared();

    @Override
    public ChatResponse doChat(ChatRequest request) {
        String system = ((SystemMessage) request.messages().getFirst()).text();
        String user = ((UserMessage) request.messages().getLast()).singleText();
        String body = JSON.writeValueAsString(Map.of("model", model, "max_tokens", request.maxOutputTokens(), "messages",
                List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user))));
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

    /** An answer that was cut at the output limit comes back empty, so it counts as a wrong one. */
    private static ChatResponse response(JsonNode answer) {
        JsonNode usage = answer.path("usage");
        JsonNode choice = answer.at("/choices/0");
        String text = "length".equals(choice.path("finish_reason").asString("")) ? ""
                : choice.at("/message/content").asString("");
        return ChatResponse.builder().aiMessage(AiMessage.from(text))
                .tokenUsage(new TokenUsage(usage.path("prompt_tokens").asInt(0), usage.path("completion_tokens").asInt(0)))
                .build();
    }
}
