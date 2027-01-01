package dev.omatheusmesmo.qlawkus.usage;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.redaction.Redaction;
import dev.omatheusmesmo.qlawkus.redaction.TierChatModel;
import dev.omatheusmesmo.qlawkus.redaction.TierStreamingChatModel;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
class UsageTotalsApiTest {

    private static final String PATH = "/api/admin/usage";
    private static final ChatRequest REQUEST = ChatRequest.builder().messages(UserMessage.from("hi")).build();
    private static final ChatResponse ANSWER = ChatResponse.builder().aiMessage(AiMessage.from("ok"))
            .tokenUsage(new TokenUsage(40, 2)).build();

    @Inject
    UsageRecorder usage;

    @Inject
    SpendGate spending;

    @Test
    void aBlockingAndAStreamedCallBothReachTheTotals() {
        int chat = inputOf("primary", "chat");
        int crew = inputOf("secondary", "crew");
        CompletableFuture<Void> arrived = new CompletableFuture<>();
        ChatModel blocking = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                return ANSWER;
            }
        };
        StreamingChatModel streaming = new StreamingChatModel() {
            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                CompletableFuture.runAsync(() -> handler.onCompleteResponse(ANSWER))
                        .whenComplete((done, failure) -> arrived.complete(null));
            }
        };

        new TierChatModel("primary", blocking, Redaction.disabled(), usage, spending).chat(REQUEST);
        List<ChatResponse> streamed = new ArrayList<>();
        WorkloadContext.runAs(WorkloadContext.CREW,
                () -> new TierStreamingChatModel("secondary", streaming, Redaction.disabled(), usage, spending)
                        .chat(REQUEST, collecting(streamed)));
        arrived.join();

        assertEquals(1, streamed.size());
        assertEquals(chat + 40, inputOf("primary", "chat"));
        assertEquals(crew + 40, inputOf("secondary", "crew"));
        owner().get(PATH).then().body("total.estimatedCost", nullValue());
    }

    private static int inputOf(String tier, String origin) {
        return owner().get(PATH).then().statusCode(200).extract()
                .path("lines.findAll { it.tier == '%s' && it.origin == '%s' }.sum { it.inputTokens } ?: 0", tier, origin);
    }

    @Test
    void theRangeIsBoundedAndADateOutsideItHasNoLines() {
        owner().get(PATH + "?from=2020-01-01&to=2020-01-31").then().statusCode(200)
                .body("from", equalTo("2020-01-01")).body("lines", hasSize(0)).body("total.calls", equalTo(0));
        owner().get(PATH + "?from=2020-02-01&to=2020-01-31").then().statusCode(400)
                .body("error", containsString("1 to 366 days"));
        owner().get(PATH + "?from=2019-01-01&to=2020-01-31").then().statusCode(400);
        owner().get(PATH + "?from=yesterday").then().statusCode(400).body("error", containsString("2027-01-31"));
    }

    @Test
    void onlyTheOwnerReadsIt() {
        given().get(PATH).then().statusCode(401);
    }

    private static StreamingChatResponseHandler collecting(List<ChatResponse> answers) {
        return new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partial) {
            }

            @Override
            public void onCompleteResponse(ChatResponse response) {
                answers.add(response);
            }

            @Override
            public void onError(Throwable error) {
                throw new AssertionError(error);
            }
        };
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }
}
