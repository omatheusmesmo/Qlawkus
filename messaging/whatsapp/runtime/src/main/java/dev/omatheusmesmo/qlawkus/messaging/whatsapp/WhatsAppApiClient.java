package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import java.time.temporal.ChronoUnit;
import java.util.List;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import dev.omatheusmesmo.qlawkus.http.HttpRetryClassifier;
import dev.omatheusmesmo.qlawkus.http.TransientHttpException;
import io.quarkus.rest.client.reactive.ClientExceptionMapper;
import io.smallrye.faulttolerance.api.ExponentialBackoff;

/**
 * {@code @Retry} covers one API call, not one message send - a caller that calls this client once
 * still only ever gets up to 4 attempts. Only {@link TransientHttpException} (429, 5xx) and
 * {@code ProcessingException} (network-level failure) are retried; every other status - a bad token
 * (401), for instance - propagates immediately since retrying it cannot succeed.
 */
@RegisterRestClient(configKey = "whatsapp-api")
@Path("/v18.0")
@Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
        TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
@ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
public interface WhatsAppApiClient {

    @POST
    @Path("/{phoneNumberId}/messages")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    SendMessageResponse sendMessage(
            @PathParam("phoneNumberId") String phoneNumberId,
            @HeaderParam("Authorization") String authorization,
            SendMessageRequest request);

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SendMessageRequest(
            @JsonProperty("messaging_product") String messagingProduct,
            @JsonProperty("recipient_type") String recipientType,
            String to,
            String type,
            TextBody text,
            Interactive interactive) {
        static SendMessageRequest textTo(String to, String body) {
            return new SendMessageRequest("whatsapp", "individual", to, "text", new TextBody(body, false), null);
        }

        static SendMessageRequest interactiveTo(String to, Interactive interactive) {
            return new SendMessageRequest("whatsapp", "individual", to, "interactive", null, interactive);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SendMessageResponse(List<MessageId> messages) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MessageId(String id) {
    }

    record TextBody(String body, @JsonProperty("preview_url") boolean previewUrl) {
    }

    /** A message with reply buttons ({@code type} "button") or a list ({@code type} "list"). */
    record Interactive(String type, Body body, Action action) {

        record Body(String text) {
        }

        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Action(List<Button> buttons, String button, List<Section> sections) {
        }

        record Button(String type, Reply reply) {
        }

        record Reply(String id, String title) {
        }

        record Section(String title, List<Row> rows) {
        }

        record Row(String id, String title) {
        }
    }

    @ClientExceptionMapper
    static RuntimeException toException(Response response) {
        return HttpRetryClassifier.classify(response);
    }
}
