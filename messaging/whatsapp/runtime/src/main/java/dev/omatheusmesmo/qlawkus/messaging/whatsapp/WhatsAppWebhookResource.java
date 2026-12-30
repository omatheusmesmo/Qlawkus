package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Path("/api/webhook/whatsapp")
public class WhatsAppWebhookResource {

    static final String SIGNATURE_HEADER = "X-Hub-Signature-256";
    private static final String SIGNATURE_PREFIX = "sha256=";
    private static final int DIGEST_BYTES = 32;
    private static final int EXPECTED_SIGNATURE_LENGTH = SIGNATURE_PREFIX.length() + (DIGEST_BYTES * 2);
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final WhatsAppProviderAdapter adapter;
    private final WhatsAppConfig config;
    private final ObjectMapper objectMapper;

    @Inject
    public WhatsAppWebhookResource(WhatsAppProviderAdapter adapter, WhatsAppConfig config, ObjectMapper objectMapper) {
        this.adapter = adapter;
        this.config = config;
        this.objectMapper = objectMapper;
    }

    @GET
    @Produces(MediaType.TEXT_PLAIN)
    public Response verify(
            @QueryParam("hub.mode") String mode,
            @QueryParam("hub.verify_token") String verifyToken,
            @QueryParam("hub.challenge") String challenge) {

        if ("subscribe".equals(mode) && config.verifyToken().equals(verifyToken)) {
            Log.info("WhatsApp webhook verified");
            return Response.ok(challenge).build();
        }
        return Response.status(Response.Status.FORBIDDEN).build();
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Uni<Response> webhook(
            @HeaderParam(SIGNATURE_HEADER) String signature,
            byte[] rawBody) {
        byte[] payload = rawBody == null ? new byte[0] : rawBody;
        if (!hasValidSignature(signature, payload)) {
            return Uni.createFrom().item(Response.status(Response.Status.UNAUTHORIZED).build());
        }
        if (payload.length == 0) {
            return Uni.createFrom().item(Response.ok().build());
        }

        WhatsAppEvent event;
        try {
            event = objectMapper.readValue(payload, WhatsAppEvent.class);
        } catch (JacksonException e) {
            Log.debug("WhatsApp webhook rejected: invalid JSON payload");
            return Uni.createFrom().item(Response.status(Response.Status.BAD_REQUEST).build());
        }

        if (event == null || event.entry() == null) {
            return Uni.createFrom().item(Response.ok().build());
        }

        event.entry().stream()
                .filter(e -> e.changes() != null)
                .flatMap(e -> e.changes().stream())
                .filter(c -> c.value() != null && c.value().messages() != null)
                .flatMap(c -> c.value().messages().stream())
                .forEach(message -> handle(message)
                        .subscribe().with(
                                r -> {
                                },
                                err -> Log.errorf(err, "WhatsApp processing error msgId=%s", message.id())));

        return Uni.createFrom().item(Response.ok().build());
    }

    private boolean hasValidSignature(String signature, byte[] payload) {
        Optional<String> configuredSecret = config.appSecret();
        if (configuredSecret.isEmpty() || configuredSecret.get().isBlank()) {
            Log.debug("WhatsApp webhook rejected: app secret is not configured");
            return false;
        }
        byte[] provided = decodeSignature(signature);
        if (provided == null) {
            Log.debug("WhatsApp webhook rejected: missing or malformed signature header");
            return false;
        }
        byte[] expected = computeHmacSha256(configuredSecret.get(), payload);
        if (!MessageDigest.isEqual(expected, provided)) {
            Log.debug("WhatsApp webhook rejected: signature mismatch");
            return false;
        }
        return true;
    }

    private static byte[] decodeSignature(String signature) {
        if (signature == null
                || !signature.startsWith(SIGNATURE_PREFIX)
                || signature.length() != EXPECTED_SIGNATURE_LENGTH) {
            return null;
        }
        try {
            byte[] decoded = HexFormat.of().parseHex(signature, SIGNATURE_PREFIX.length(), signature.length());
            return decoded.length == DIGEST_BYTES ? decoded : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] computeHmacSha256(String secret, byte[] payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(payload);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute " + HMAC_ALGORITHM, e);
        }
    }

    private Uni<?> handle(WhatsAppEvent.Message message) {
        return switch (message.type()) {
            case "interactive" -> adapter.handleButtonReply(message);
            case "reaction" -> adapter.handleReaction(message);
            case null, default -> adapter.receive(adapter.mapEvent(message));
        };
    }
}
