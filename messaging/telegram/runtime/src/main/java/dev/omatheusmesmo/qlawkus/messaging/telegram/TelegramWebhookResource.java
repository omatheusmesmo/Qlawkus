package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.function.Function;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.artifact.ArtifactLibrary;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;

@Path("/api/webhook/telegram")
public class TelegramWebhookResource {

    static final String SECRET_HEADER = "X-Telegram-Bot-Api-Secret-Token";

    private final TelegramProviderAdapter adapter;
    private final TelegramConfig config;
    private final Instance<ArtifactLibrary> artifacts;

    @Inject
    public TelegramWebhookResource(TelegramProviderAdapter adapter, TelegramConfig config,
            Instance<ArtifactLibrary> artifacts) {
        this.adapter = adapter;
        this.config = config;
        this.artifacts = artifacts;
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Uni<Response> webhook(@HeaderParam(SECRET_HEADER) String token, TelegramUpdate update) {
        boolean filesEnabled = artifacts.isResolvable();
        // File tools can export local results, so only accept updates from the configured transport.
        if (filesEnabled && !"webhook".equalsIgnoreCase(config.mode())) {
            return Uni.createFrom().item(Response.status(Response.Status.NOT_FOUND).build());
        }
        var secret = config.webhookSecretToken();
        if ((filesEnabled && secret.isEmpty()) || (secret.isPresent() && !matches(secret.get(), token))) {
            return Uni.createFrom().item(Response.status(Response.Status.FORBIDDEN).build());
        }
        if (update != null && update.callbackQuery() != null) {
            return authenticated(update, adapter::handleCallback, secret.isPresent());
        }
        if (update != null && update.messageReaction() != null) {
            return authenticated(update, adapter::handleReaction, secret.isPresent());
        }
        if (update == null || update.message() == null) {
            return Uni.createFrom().item(Response.ok().build());
        }

        if (secret.isEmpty() && update.message().hasAttachments()) {
            return Uni.createFrom().item(Response.status(Response.Status.FORBIDDEN).build());
        }

        Uni.createFrom().item(update)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .flatMap(adapter::receiveUpdate)
                .subscribe().with(
                        r -> {
                        },
                        err -> Log.errorf(err, "Telegram processing error updateId=%d", update.updateId()));

        return Uni.createFrom().item(Response.ok().build());
    }

    /**
     * A button press can approve a gated action and a reaction rates a reply, so both are accepted only from a webhook
     * that proves it is Telegram's: without the secret header anyone who knows the owner's numeric id could forge one.
     */
    private static Uni<Response> authenticated(TelegramUpdate update, Function<TelegramUpdate, Uni<Void>> handler,
            boolean authenticated) {
        if (!authenticated) {
            return Uni.createFrom().item(Response.status(Response.Status.FORBIDDEN).build());
        }
        handler.apply(update)
                .subscribe().with(
                        r -> {
                        },
                        err -> Log.errorf(err, "Telegram processing error updateId=%d", update.updateId()));
        return Uni.createFrom().item(Response.ok().build());
    }

    private static boolean matches(String secret, String token) {
        return token != null && MessageDigest.isEqual(
                secret.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
    }
}
