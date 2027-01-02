package dev.omatheusmesmo.qlawkus.model.anthropic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.ToolChoice;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.omatheusmesmo.qlawkus.model.IncompleteResponseException;
import dev.omatheusmesmo.qlawkus.model.ModelFallbackConfig;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.model.PermanentFailures;
import dev.omatheusmesmo.qlawkus.model.TokenUsageNormalizer;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Drives the real {@code quarkus-langchain4j-anthropic} client through {@code AnthropicTierSource},
 * {@code ModelTiers} and {@code FallbackChatModel}/{@code FallbackStreamingChatModel} against WireMock.
 * No OpenAI key is configured, proving the Anthropic kind starts on its own.
 */
@QuarkusTest
@TestProfile(AnthropicWireMockTest.AnthropicProfile.class)
@ConnectWireMock
class AnthropicWireMockTest {

    private static final String MESSAGES = "/v1/messages";
    private static final String PRIMARY = "claude-sonnet-5-6";
    private static final String SECONDARY = "claude-haiku-5-5";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static class AnthropicProfile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "LLM_KIND", "anthropic",
                    "LLM_API_KEY", "sk-ant-test-only",
                    "qlawkus.model.retry-max-attempts", "1",
                    "qlawkus.model.retry-initial-delay", "20ms",
                    "qlawkus.model.retry-max-delay", "100ms",
                    "qlawkus.model.retry-max-duration", "2s",
                    "qlawkus.model.circuit-breaker-reset-timeout", "60s");
        }
    }

    WireMock wiremock;

    @Inject
    ChatModel chatModel;

    @Inject
    StreamingChatModel streamingChatModel;

    @Inject
    TokenUsageNormalizer normalizer;

    @Inject
    PermanentFailures permanentFailures;

    private final List<StubMapping> stubs = new ArrayList<>();

    @BeforeEach
    void resetState() {
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_SECONDARY_CHAT);
        wiremock.resetRequests();
    }

    @AfterEach
    void removeStubs() {
        stubs.forEach(wiremock::removeStubMapping);
        stubs.clear();
    }

    @Test
    void blockingToolLoopOmitsUnsupportedFieldsAndPreservesMidConversationSystemText() {
        stubJson(PRIMARY, """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                 "content":[{"type":"tool_use","id":"tu_1","name":"lookup","input":{"key":"alpha"}}],
                 "stop_reason":"tool_use",
                 "usage":{"input_tokens":100,"cache_read_input_tokens":50,"cache_creation_input_tokens":20,"output_tokens":10}}
                """);

        ToolSpecification tool = ToolSpecification.builder().name("lookup").description("Look up a value").build();
        ChatRequest firstReq = ChatRequest.builder()
                .messages(SystemMessage.from("You are helpful."), UserMessage.from("Find alpha"),
                        SystemMessage.from("MID_CONV_NOTE_123"))
                .parameters(ChatRequestParameters.builder()
                        .toolSpecifications(List.of(tool))
                        .temperature(0.3)
                        .topP(0.9)
                        .topK(40)
                        .toolChoice(ToolChoice.REQUIRED)
                        .build())
                .build();

        ChatResponse first = chatModel.chat(firstReq);
        assertTrue(first.aiMessage().hasToolExecutionRequests());
        ToolExecutionRequest call = first.aiMessage().toolExecutionRequests().getFirst();
        assertEquals("lookup", call.name());
        assertEquals(170, normalizer.normalize(first.tokenUsage()).inputTokens());
        assertEquals(50, normalizer.normalize(first.tokenUsage()).cachedInputTokens());
        assertEquals(20, normalizer.normalize(first.tokenUsage()).cacheWriteInputTokens());

        LoggedRequest sent = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES))).getFirst();
        JsonNode body = MAPPER.readTree(sent.getBodyAsString());
        assertFalse(body.has("temperature"), sent.getBodyAsString());
        assertFalse(body.has("top_p"), sent.getBodyAsString());
        assertFalse(body.has("top_k"), sent.getBodyAsString());
        assertFalse(body.has("tool_choice"), sent.getBodyAsString());
        assertFalse(body.has("thinking"), sent.getBodyAsString());
        assertTrue(sent.getBodyAsString().contains("MID_CONV_NOTE_123"), sent.getBodyAsString());

        stubs.forEach(wiremock::removeStubMapping);
        stubs.clear();
        stubJson(PRIMARY, """
                {"id":"msg_2","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                 "content":[{"type":"text","text":"Result is 42"}],
                 "stop_reason":"end_turn",
                 "usage":{"input_tokens":120,"output_tokens":15}}
                """);

        ChatResponse second = chatModel.chat(ChatRequest.builder()
                .messages(SystemMessage.from("You are helpful."), UserMessage.from("Find alpha"),
                        first.aiMessage(), ToolExecutionResultMessage.from(call, "{\"value\":42}"))
                .toolSpecifications(tool)
                .build());
        assertEquals("Result is 42", second.aiMessage().text());
    }

    @Test
    void backgroundJsonCallOmitsSamplingAndThinkingParameters() {
        stubJson(PRIMARY, """
                {"id":"msg_json","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                 "content":[{"type":"text","text":"{\\"ok\\":true}"}],
                 "stop_reason":"end_turn",
                 "usage":{"input_tokens":40,"output_tokens":10}}
                """);

        ResponseFormat jsonSchema = ResponseFormat.builder()
                .type(ResponseFormatType.JSON)
                .jsonSchema(JsonSchema.builder()
                        .name("ping")
                        .rootElement(JsonObjectSchema.builder().addBooleanProperty("ok").required("ok").build())
                        .build())
                .build();
        ChatResponse response = WorkloadContext.callAs(WorkloadContext.BATCH,
                () -> chatModel.chat(ChatRequest.builder()
                        .messages(SystemMessage.from("Return JSON"), UserMessage.from("ping"))
                        .parameters(ChatRequestParameters.builder()
                                .responseFormat(jsonSchema)
                                .temperature(0.0)
                                .topP(1.0)
                                .build())
                        .build()));

        assertEquals("{\"ok\":true}", response.aiMessage().text());
        LoggedRequest sent = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES))).getFirst();
        JsonNode body = MAPPER.readTree(sent.getBodyAsString());
        assertFalse(body.has("temperature"), sent.getBodyAsString());
        assertFalse(body.has("top_p"), sent.getBodyAsString());
        assertFalse(body.has("top_k"), sent.getBodyAsString());
        assertFalse(body.has("thinking"), sent.getBodyAsString());
    }

    @Test
    void streamingToolLoopAndCachedTokensWork() throws Exception {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY)))
                .willReturn(WireMock.aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody(
                                """
                                        event: message_start
                                        data: {"type":"message_start","message":{"id":"msg_s1","type":"message","role":"assistant","model":"claude-sonnet-5-6","usage":{"input_tokens":80,"cache_read_input_tokens":40,"cache_creation_input_tokens":10,"output_tokens":0}}}

                                        event: content_block_start
                                        data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tu_s1","name":"lookup","input":{}}}

                                        event: content_block_delta
                                        data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\\"k\\":\\"v\\"}"}}

                                        event: content_block_stop
                                        data: {"type":"content_block_stop","index":0}

                                        event: message_delta
                                        data: {"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":12}}

                                        event: message_stop
                                        data: {"type":"message_stop"}

                                        """))));

        ChatResponse response = stream(ChatRequest.builder()
                .messages(UserMessage.from("hi"))
                .toolSpecifications(ToolSpecification.builder().name("lookup").description("Lookup").build())
                .build());

        assertTrue(response.aiMessage().hasToolExecutionRequests());
        assertEquals("lookup", response.aiMessage().toolExecutionRequests().getFirst().name());
        assertEquals(130, normalizer.normalize(response.tokenUsage()).inputTokens());
        assertEquals(40, normalizer.normalize(response.tokenUsage()).cachedInputTokens());
        assertEquals(10, normalizer.normalize(response.tokenUsage()).cacheWriteInputTokens());
    }

    @Test
    void unauthorizedIsNotRetriedAndHintsLlmApiKey() {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .willReturn(WireMock.aResponse().withStatus(401)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"bad\"}}"))));

        AuthenticationException failure = assertThrows(AuthenticationException.class,
                () -> chatModel.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build()));
        assertTrue(ModelProblems.explain(failure).contains("LLM_API_KEY"));
        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES)));
    }

    @Test
    void notFoundFallsBackToSecondaryWithoutRetryingPrimary() {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY)))
                .willReturn(WireMock.aResponse().withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"type\":\"error\",\"error\":{\"type\":\"not_found_error\",\"message\":\"missing\"}}"))));
        stubJson(SECONDARY, """
                {"id":"msg_sec","type":"message","role":"assistant","model":"claude-haiku-5-5",
                 "content":[{"type":"text","text":"from-haiku"}],
                 "stop_reason":"end_turn","usage":{"input_tokens":10,"output_tokens":5}}
                """);

        ChatResponse response = chatModel.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build());
        assertEquals("from-haiku", response.aiMessage().text());
        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES))
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(PRIMARY))));
        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES))
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(SECONDARY))));
    }

    @Test
    void rateLimitWithRetryAfterIsRetriedAndSucceeds() {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .inScenario("rate-limit").whenScenarioStateIs("Started")
                .willReturn(WireMock.aResponse().withStatus(429)
                        .withHeader("Retry-After", "0")
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"limit\"}}"))
                .willSetStateTo("ok")));
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .inScenario("rate-limit").whenScenarioStateIs("ok")
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":"msg_ok","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                                 "content":[{"type":"text","text":"after-429"}],
                                 "stop_reason":"end_turn","usage":{"input_tokens":10,"output_tokens":5}}
                                """))));

        ChatResponse response = chatModel.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build());
        assertEquals("after-429", response.aiMessage().text());
        wiremock.verifyThat(2, WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES)));
    }

    @Test
    void overloaded529CountsAsTransientAndRetries() {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .willReturn(WireMock.aResponse().withStatus(529)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"busy\"}}"))));
        int before = permanentFailures.streak("chat", WorkloadContext.INTERACTIVE).consecutive();
        assertThrows(RuntimeException.class,
                () -> chatModel.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build()));
        assertEquals(before, permanentFailures.streak("chat", WorkloadContext.INTERACTIVE).consecutive(),
                "529 is transient and must not increment the permanent failure streak");
        wiremock.verifyThat(WireMock.moreThanOrExactly(2), WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES)));

        stubs.forEach(wiremock::removeStubMapping);
        stubs.clear();
        wiremock.resetRequests();
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_CHAT);
        CircuitBreakerMaintenance.get().reset(ModelFallbackConfig.CIRCUIT_BREAKER_SECONDARY_CHAT);

        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .inScenario("overloaded").whenScenarioStateIs("Started")
                .willReturn(WireMock.aResponse().withStatus(529)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"busy\"}}"))
                .willSetStateTo("ok")));
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .inScenario("overloaded").whenScenarioStateIs("ok")
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":"msg_ok","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                                 "content":[{"type":"text","text":"after-529"}],
                                 "stop_reason":"end_turn","usage":{"input_tokens":10,"output_tokens":5}}
                                """))));

        ChatResponse response = chatModel.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build());
        assertEquals("after-529", response.aiMessage().text());
        wiremock.verifyThat(2, WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES)));
    }

    @Test
    void streamingErrorEventForAuthenticationIsNotRetriedAndClassifiedAs401() {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .willReturn(WireMock.aResponse().withStatus(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("""
                                event: error
                                data: {"type":"error","error":{"type":"authentication_error","message":"invalid key"}}

                                """))));

        Throwable failure = assertThrows(Throwable.class,
                () -> stream(ChatRequest.builder().messages(UserMessage.from("hi")).build()));
        assertTrue(ModelProblems.explain(failure).contains("LLM_API_KEY"), failure.toString());
        wiremock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo(MESSAGES)));
    }

    @Test
    void blankRefusalAndBlankMaxTokensThrowIncompleteResponseException() {
        stubJson(PRIMARY, """
                {"id":"msg_ref","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                 "content":[],"stop_reason":"refusal","usage":{"input_tokens":10,"output_tokens":0}}
                """);
        assertThrows(IncompleteResponseException.class,
                () -> chatModel.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build()));

        stubs.forEach(wiremock::removeStubMapping);
        stubs.clear();
        stubJson(PRIMARY, """
                {"id":"msg_cut","type":"message","role":"assistant","model":"claude-sonnet-5-6",
                 "content":[],"stop_reason":"max_tokens","usage":{"input_tokens":10,"output_tokens":16000}}
                """);
        assertThrows(IncompleteResponseException.class,
                () -> chatModel.chat(ChatRequest.builder().messages(UserMessage.from("hi")).build()));
    }

    private void stubJson(String model, String body) {
        stubs.add(wiremock.register(WireMock.post(WireMock.urlEqualTo(MESSAGES))
                .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(model)))
                .willReturn(WireMock.aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body))));
    }

    private ChatResponse stream(ChatRequest request) throws Exception {
        CompletableFuture<ChatResponse> done = new CompletableFuture<>();
        streamingChatModel.chat(request, new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partialResponse) {
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                done.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                done.completeExceptionally(error);
            }
        });
        ChatResponse response = done.get(10, TimeUnit.SECONDS);
        assertNotNull(response);
        AiMessage msg = response.aiMessage();
        assertNotNull(msg);
        return response;
    }
}
