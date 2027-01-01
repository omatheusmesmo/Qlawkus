package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.messaging.DeliveryProblems;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * Brings the bot's Telegram profile in line with the brand at startup: the name, the description, the short
 * description and the command menu. The Bot API cannot set the profile photo, so that stays a BotFather step.
 * Each value is read first and written only when it differs, so a restart that changes nothing makes no
 * write, and Telegram's name rate limit is not spent. It runs on a worker thread so the boot never waits for it.
 */
@ApplicationScoped
public class TelegramProfileSync {

    public static final List<TelegramBotClient.BotCommand> COMMANDS = List.of(
            new TelegramBotClient.BotCommand("approve", "Approve a pending request, using the id from its notice"),
            new TelegramBotClient.BotCommand("deny", "Deny a pending request, using the id from its notice"),
            new TelegramBotClient.BotCommand("verbose", "Cycle how much tool activity this chat shows"),
            new TelegramBotClient.BotCommand("reset", "Clear this chat's context and start fresh"),
            new TelegramBotClient.BotCommand("pause", "Stop what the agent starts by itself; add off to go on, status to ask"),
            new TelegramBotClient.BotCommand("status", "Show what the agent is doing right now"),
            new TelegramBotClient.BotCommand("btw", "Ask a side question without interrupting the running task"),
            new TelegramBotClient.BotCommand("new", "Start a task session in this chat"),
            new TelegramBotClient.BotCommand("sessions", "List your active sessions"),
            new TelegramBotClient.BotCommand("resume", "Resume a session here by number or title"),
            new TelegramBotClient.BotCommand("close", "Close a session after confirming"),
            new TelegramBotClient.BotCommand("context", "Show how full this session's context is"),
            new TelegramBotClient.BotCommand("answer", "Answer a background crew worker's question"),
            new TelegramBotClient.BotCommand("note", "Send a note to a background crew or worker"));

    private final TelegramConfig config;
    private final TelegramBotClient botClient;
    private final BrandTokens brand;

    @Inject
    public TelegramProfileSync(TelegramConfig config, @RestClient TelegramBotClient botClient, BrandTokens brand) {
        this.config = config;
        this.botClient = botClient;
        this.brand = brand;
    }

    void onStart(@Observes StartupEvent ignored) {
        if (!config.syncProfile()) {
            return;
        }
        Optional<String> token = config.botToken().filter(value -> !value.isBlank());
        if (token.isEmpty()) {
            return;
        }
        Infrastructure.getDefaultWorkerPool().execute(() -> sync(token.get()));
    }

    public static String description(String brandName) {
        return brandName + " is a personal agent that runs on its owner's machine and answers only its owner.";
    }

    public ProfileSyncResult sync(String token) {
        List<String> updated = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        Throwable firstCause = null;
        for (Step step : steps(token)) {
            try {
                if (step.apply().getAsBoolean()) {
                    updated.add(step.label());
                }
            } catch (RuntimeException failure) {
                failed.add(step.label());
                firstCause = firstCause == null ? failure : firstCause;
            }
        }
        if (!failed.isEmpty()) {
            Log.warnf("Telegram: profile sync failed for %s: %s",
                    String.join(", ", failed), DeliveryProblems.explain("telegram", firstCause));
        } else if (!updated.isEmpty()) {
            Log.infof("Telegram: profile synced: %s", String.join(", ", updated));
        }
        return new ProfileSyncResult(updated, failed);
    }

    private List<Step> steps(String token) {
        return List.of(
                new Step("name", () -> writeIfDifferent(brand.name(), () -> storedName(token),
                        value -> botClient.setMyName(token, new TelegramBotClient.SetMyNameRequest(value)))),
                new Step("description", () -> writeIfDifferent(description(brand.name()),
                        () -> storedDescription(token),
                        value -> botClient.setMyDescription(token, new TelegramBotClient.SetMyDescriptionRequest(value)))),
                new Step("short description", () -> writeIfDifferent(brand.tagline(),
                        () -> storedShortDescription(token),
                        value -> botClient.setMyShortDescription(token,
                                new TelegramBotClient.SetMyShortDescriptionRequest(value)))),
                new Step("commands", () -> writeCommandsIfDifferent(token)));
    }

    private String storedName(String token) {
        TelegramBotClient.BotNameResponse response = botClient.getMyName(token);
        return response == null || response.result() == null ? null : response.result().name();
    }

    private String storedDescription(String token) {
        TelegramBotClient.BotDescriptionResponse response = botClient.getMyDescription(token);
        return response == null || response.result() == null ? null : response.result().description();
    }

    private String storedShortDescription(String token) {
        TelegramBotClient.BotShortDescriptionResponse response = botClient.getMyShortDescription(token);
        return response == null || response.result() == null ? null : response.result().shortDescription();
    }

    private boolean writeCommandsIfDifferent(String token) {
        TelegramBotClient.BotCommandsResponse response = botClient.getMyCommands(token);
        List<TelegramBotClient.BotCommand> stored = response == null || response.result() == null
                ? List.of()
                : response.result();
        if (COMMANDS.equals(stored)) {
            return false;
        }
        botClient.setMyCommands(token, new TelegramBotClient.SetMyCommandsRequest(COMMANDS));
        return true;
    }

    private static boolean writeIfDifferent(String desired, Supplier<String> stored, Consumer<String> write) {
        if (desired.equals(stored.get())) {
            return false;
        }
        write.accept(desired);
        return true;
    }

    private record Step(String label, BooleanSupplier apply) {
    }

    public record ProfileSyncResult(List<String> updated, List<String> failed) {
    }
}
