package dev.omatheusmesmo.qlawkus.messaging.slack;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * The two endpoints Slack calls. When a signing secret is configured both check Slack's request signature over
 * the raw body before reading it, which is why they take the body as text: parsing first would leave nothing to
 * verify. A button press can approve a gated action, so the interactivity endpoint accepts nothing at all
 * without a secret; the events endpoint keeps accepting unsigned requests without one, as before.
 */
@Path("/api/webhook/slack")
public class SlackWebhookResource {

    static final String SIGNATURE_HEADER = "X-Slack-Signature";
    static final String TIMESTAMP_HEADER = "X-Slack-Request-Timestamp";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PAYLOAD_FIELD = "payload";

    private final SlackProviderAdapter adapter;
    private final SlackConfig config;

    Clock clock = Clock.systemUTC();

    @Inject
    public SlackWebhookResource(SlackProviderAdapter adapter, SlackConfig config) {
        this.adapter = adapter;
        this.config = config;
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Uni<Response> webhook(@HeaderParam(TIMESTAMP_HEADER) String timestamp,
            @HeaderParam(SIGNATURE_HEADER) String signature, String body) {
        Optional<String> secret = config.signingSecret();
        if (secret.isPresent() && !SlackSignature.isValid(secret.get(), timestamp, signature, body, clock.instant())) {
            return refused();
        }
        SlackEvent event = parse(body, SlackEvent.class);
        if (event == null) {
            return Uni.createFrom().item(Response.ok().build());
        }

        if (SlackEvent.TYPE_URL_VERIFICATION.equals(event.type())) {
            return Uni.createFrom().item(
                    Response.ok(new ChallengeResponse(event.challenge())).build());
        }

        if (SlackEvent.TYPE_EVENT_CALLBACK.equals(event.type()) && event.event() != null) {
            SlackEvent.InnerEvent inner = event.event();
            if ("message".equals(inner.type()) && inner.user() != null) {
                adapter.receive(adapter.mapEvent(inner))
                        .subscribe().with(
                                r -> {
                                },
                                err -> Log.errorf(err, "Slack processing error user=%s", inner.user()));
            } else if (SlackEvent.TYPE_REACTION_ADDED.equals(inner.type())
                    || SlackEvent.TYPE_REACTION_REMOVED.equals(inner.type())) {
                adapter.handleReaction(inner)
                        .subscribe().with(
                                r -> {
                                },
                                err -> Log.errorf(err, "Slack reaction processing error user=%s", inner.user()));
            }
        }

        return Uni.createFrom().item(Response.ok().build());
    }

    /**
     * Slack expects an answer within three seconds, so the press is acknowledged at once and handled after it.
     */
    @POST
    @Path("/interactivity")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Uni<Response> interactivity(@HeaderParam(TIMESTAMP_HEADER) String timestamp,
            @HeaderParam(SIGNATURE_HEADER) String signature, String body) {
        Optional<String> secret = config.signingSecret();
        if (secret.isEmpty() || !SlackSignature.isValid(secret.get(), timestamp, signature, body, clock.instant())) {
            return refused();
        }
        SlackInteraction interaction = parse(payloadOf(body), SlackInteraction.class);
        if (interaction != null) {
            adapter.handlePress(interaction).subscribe().with(
                    done -> {
                    },
                    err -> Log.errorf(err, "Slack button press processing error"));
        }
        return Uni.createFrom().item(Response.ok().build());
    }

    private static Uni<Response> refused() {
        return Uni.createFrom().item(Response.status(Response.Status.UNAUTHORIZED).build());
    }

    private static String payloadOf(String body) {
        for (String pair : body.split("&")) {
            int separator = pair.indexOf('=');
            if (separator > 0 && PAYLOAD_FIELD.equals(pair.substring(0, separator))) {
                return URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static <T> T parse(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readValue(json, type);
        } catch (JacksonException malformed) {
            Log.warnf("Slack: unreadable %s body", type.getSimpleName());
            return null;
        }
    }

    record ChallengeResponse(@JsonProperty("challenge") String challenge) {
    }
}
