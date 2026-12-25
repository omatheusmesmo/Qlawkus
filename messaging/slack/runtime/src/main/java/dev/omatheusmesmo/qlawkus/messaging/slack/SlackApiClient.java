package dev.omatheusmesmo.qlawkus.messaging.slack;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.omatheusmesmo.qlawkus.http.HttpRetryClassifier;
import dev.omatheusmesmo.qlawkus.http.TransientHttpException;
import io.quarkus.rest.client.reactive.ClientExceptionMapper;
import io.smallrye.faulttolerance.api.ExponentialBackoff;
import org.eclipse.microprofile.faulttolerance.Retry;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * {@code @Retry} covers one API call, not one message send - a caller that calls this client once
 * still only ever gets up to 4 attempts. Only {@link TransientHttpException} (429, 5xx) and
 * {@code ProcessingException} (network-level failure) are retried; every other status - a bad token
 * (401), for instance - propagates immediately since retrying it cannot succeed.
 */
@RegisterRestClient(configKey = "slack-api")
@Path("/api")
@Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS,
        jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS,
        retryOn = {TransientHttpException.class, jakarta.ws.rs.ProcessingException.class})
@ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
public interface SlackApiClient {

    @POST
    @Path("/chat.postMessage")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    ApiResponse postMessage(
            @HeaderParam("Authorization") String authorization,
            PostMessageRequest request
    );

    @POST
    @Path("/chat.postMessage")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    ApiResponse postCard(
            @HeaderParam("Authorization") String authorization,
            CardMessageRequest request
    );

    @POST
    @Path("/chat.update")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    ApiResponse updateCard(
            @HeaderParam("Authorization") String authorization,
            ChatUpdateRequest request
    );

    /**
     * A plain text post. Slack unfurls links and media by fetching them from its own servers on
     * delivery, so a URL carrying private data would leak it; both flags are always sent as
     * {@code false}, because an absent field means Slack's default, which unfurls.
     */
    record PostMessageRequest(
            String channel,
            String text,
            @JsonProperty("thread_ts") String threadTs,
            @JsonProperty("mrkdwn") boolean markdown,
            @JsonProperty("unfurl_links") boolean unfurlLinks,
            @JsonProperty("unfurl_media") boolean unfurlMedia
    ) {
        public PostMessageRequest(String channel, String text, boolean markdown) {
            this(channel, text, null, markdown, false, false);
        }
    }

    record CardMessageRequest(
            String channel,
            String text,
            List<Attachment> attachments,
            @JsonProperty("unfurl_links") boolean unfurlLinks,
            @JsonProperty("unfurl_media") boolean unfurlMedia
    ) {}

    record ChatUpdateRequest(
            String channel,
            String ts,
            String text,
            List<Attachment> attachments
    ) {}

    record Attachment(String color, List<SlackBlock> blocks) {}

    /** Slack answers 200 with {@code ok: false} for a refused request, so the adapter checks it. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApiResponse(boolean ok, String ts, String error) {}

    @ClientExceptionMapper
    static RuntimeException toException(Response response) {
        return HttpRetryClassifier.classify(response);
    }
}
