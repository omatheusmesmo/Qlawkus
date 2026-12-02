package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.messaging.DeliveryProblems;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.emoji.Emoji;
import discord4j.discordjson.json.ApplicationEmojiCreateRequest;
import discord4j.discordjson.json.ApplicationEmojiDataList;
import discord4j.discordjson.json.EmojiData;
import discord4j.rest.service.EmojiService;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The status marks as the application's own emoji, so a card's title shows the brand mark drawn as an image instead
 * of the Unicode glyph. Uploaded once per name at connect, and reused by name on the next start. A mark that is not
 * uploaded keeps its glyph, so every failure here only changes how a card looks.
 */
@ApplicationScoped
public class DiscordAppEmojis {

    static final String RESOURCE_DIR = "/discord/emojis/";

    private static final String PNG_DATA_URI = "data:image/png;base64,";

    static final List<BrandEmoji> BRAND_EMOJIS = List.of(
            new BrandEmoji("qlawkus_working", BrandMarks.WORKING, "mark-working.png"),
            new BrandEmoji("qlawkus_done", BrandMarks.DONE, "mark-done.png"),
            new BrandEmoji("qlawkus_needs_you", BrandMarks.NEEDS_YOU, "mark-needs-you.png"),
            new BrandEmoji("qlawkus_failed", BrandMarks.FAILED, "mark-failed.png"),
            new BrandEmoji("qlawkus_waiting", BrandMarks.WAITING, "mark-waiting.png"));

    private volatile Map<String, String> markups = Map.of();

    private volatile Map<String, Emoji> reactions = Map.of();

    /**
     * Replaces the glyph that starts the text with the application emoji for it, when one is uploaded. Only a glyph
     * at the very start followed by a space is replaced, so model text that contains a glyph is left as written.
     */
    public String decorate(String text) {
        for (Map.Entry<String, String> entry : markups.entrySet()) {
            String glyph = entry.getKey();
            if (text.startsWith(glyph + " ")) {
                return entry.getValue() + text.substring(glyph.length());
            }
        }
        return text;
    }

    /**
     * The application emoji for a status mark, to react with. Empty when the mark is not uploaded, so the caller picks
     * its own Unicode fallback.
     */
    public Optional<Emoji> reaction(String mark) {
        return Optional.ofNullable(reactions.get(mark));
    }

    /**
     * Lists the application's emoji, uploads the brand marks that are missing by name and records the emoji each mark
     * resolves to. Runs asynchronously on the REST client and never throws; a failed list uploads nothing.
     */
    void sync(GatewayDiscordClient gateway, String applicationId) {
        if (applicationId == null || applicationId.isBlank()) {
            Log.warn("Discord: application emojis not uploaded, application-id is not set. Set qlawkus.messaging.discord.application-id to the Application ID from the Developer Portal so the status marks can be drawn as emoji");
            return;
        }
        Optional<Long> appId = parseApplicationId(applicationId);
        if (appId.isEmpty()) {
            Log.warn("Discord: application emojis not uploaded, application-id is not numeric. Set qlawkus.messaging.discord.application-id to the numeric Application ID from the Developer Portal");
            return;
        }
        Flux.defer(() -> {
                    EmojiService emojis = gateway.getRestClient().getEmojiService();
                    return emojis.getApplicationEmojis(appId.get())
                            .flatMapMany(existing -> resolveAll(emojis, appId.get(), existing));
                })
                .collectList()
                .subscribe(resolved -> {
                            Map<String, String> markupsByMark = new HashMap<>();
                            Map<String, Emoji> reactionsByMark = new HashMap<>();
                            resolved.forEach(mark -> {
                                markupsByMark.put(mark.mark(), mark.markup());
                                reactionsByMark.put(mark.mark(), mark.reaction());
                            });
                            markups = Map.copyOf(markupsByMark);
                            reactions = Map.copyOf(reactionsByMark);
                            Log.infof("Discord: %d of %d status marks ready as application emoji", resolved.size(),
                                    BRAND_EMOJIS.size());
                        },
                        error -> Log.warnf("Discord: application emojis not listed, status marks keep their glyphs: %s",
                                DeliveryProblems.explain("discord", error, DiscordProviderAdapter.failureOf(error))));
    }

    private Flux<Resolved> resolveAll(EmojiService emojis, long appId, ApplicationEmojiDataList existing) {
        Map<String, EmojiData> byName = new HashMap<>();
        existing.items().forEach(emoji -> emoji.name().ifPresent(name -> byName.put(name, emoji)));
        return Flux.fromIterable(BRAND_EMOJIS)
                .concatMap(brand -> resolve(emojis, appId, brand, byName.get(brand.name())));
    }

    private Mono<Resolved> resolve(EmojiService emojis, long appId, BrandEmoji brand, EmojiData present) {
        if (present != null) {
            return markOf(brand, present).map(Mono::just).orElseGet(Mono::empty);
        }
        return Mono.fromCallable(() -> pngDataUri(brand.resource()))
                .flatMap(image -> emojis.createApplicationEmoji(appId, ApplicationEmojiCreateRequest.builder()
                        .name(brand.name())
                        .image(image)
                        .build()))
                .flatMap(uploaded -> {
                    Log.infof("Discord: uploaded application emoji %s", brand.name());
                    return markOf(brand, uploaded).map(Mono::just).orElseGet(Mono::empty);
                })
                .onErrorResume(error -> {
                    Log.warnf("Discord: application emoji %s not uploaded, its status mark keeps its glyph: %s",
                            brand.name(), DeliveryProblems.explain("discord", error, DiscordProviderAdapter.failureOf(error)));
                    return Mono.empty();
                });
    }

    private static Optional<Resolved> markOf(BrandEmoji brand, EmojiData emoji) {
        return emoji.id().map(id -> new Resolved(brand.mark(), brand.name(), Snowflake.of(id.asString())));
    }

    private static String pngDataUri(String resource) throws IOException {
        try (InputStream in = DiscordAppEmojis.class.getResourceAsStream(RESOURCE_DIR + resource)) {
            if (in == null) {
                throw new IOException("missing brand mark " + resource);
            }
            return PNG_DATA_URI + Base64.getEncoder().encodeToString(in.readAllBytes());
        }
    }

    private static Optional<Long> parseApplicationId(String applicationId) {
        try {
            return Optional.of(Long.parseLong(applicationId.strip()));
        } catch (NumberFormatException notANumber) {
            return Optional.empty();
        }
    }

    record BrandEmoji(String name, String mark, String resource) {
    }

    private record Resolved(String mark, String name, Snowflake id) {

        String markup() {
            return "<:" + name + ":" + id.asString() + ">";
        }

        Emoji reaction() {
            return Emoji.custom(id, name, false);
        }
    }
}
