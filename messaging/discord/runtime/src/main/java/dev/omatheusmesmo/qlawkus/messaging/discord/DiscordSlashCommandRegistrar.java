package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.messaging.DeliveryProblems;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.command.ApplicationCommandOption;
import discord4j.discordjson.json.ApplicationCommandOptionData;
import discord4j.discordjson.json.ApplicationCommandRequest;
import io.quarkus.logging.Log;

@ApplicationScoped
public class DiscordSlashCommandRegistrar {

    public void register(GatewayDiscordClient gateway, String applicationId, Optional<String> guildId) {
        if (applicationId == null || applicationId.isBlank()) {
            Log.warn("Discord: application-id not configured, slash commands will not be registered");
            return;
        }

        long appId;
        try {
            appId = Long.parseLong(applicationId);
        } catch (NumberFormatException e) {
            Log.errorf("Discord: invalid application-id '%s', must be numeric", applicationId);
            return;
        }

        if (guildId.isPresent() && !guildId.get().isBlank()) {
            long guildIdNum;
            try {
                guildIdNum = Long.parseLong(guildId.get());
            } catch (NumberFormatException e) {
                Log.errorf("Discord: invalid guild-id '%s', must be numeric", guildId.get());
                return;
            }
            for (ApplicationCommandRequest command : commands()) {
                gateway.getRestClient().getApplicationService()
                        .createGuildApplicationCommand(appId, guildIdNum, command)
                        .subscribe(
                                registered -> Log.infof("Discord: slash command /%s registered to guild=%s (id=%s, instant)",
                                        command.name(), guildId.get(), registered.id()),
                                err -> Log.errorf(err, "Discord: failed to register guild slash command /%s: %s",
                                        command.name(),
                                        DeliveryProblems.explain("discord", err, DiscordProviderAdapter.failureOf(err))));
            }
        } else {
            for (ApplicationCommandRequest command : commands()) {
                gateway.getRestClient().getApplicationService()
                        .createGlobalApplicationCommand(appId, command)
                        .subscribe(
                                registered -> Log.infof(
                                        "Discord: slash command /%s registered globally (id=%s, may take up to 1h to propagate)",
                                        command.name(), registered.id()),
                                err -> Log.errorf(err, "Discord: failed to register global slash command /%s: %s",
                                        command.name(),
                                        DeliveryProblems.explain("discord", err, DiscordProviderAdapter.failureOf(err))));
            }
        }
    }

    static List<ApplicationCommandRequest> commands() {
        ApplicationCommandRequest qlawkus = ApplicationCommandRequest.builder()
                .name("qlawkus")
                .description("Interact with the Qlawkus autonomous engineering agent")
                .addOption(ApplicationCommandOptionData.builder()
                        .name("ask")
                        .description("Ask the agent a question")
                        .type(ApplicationCommandOption.Type.SUB_COMMAND.getValue())
                        .addOption(ApplicationCommandOptionData.builder()
                                .name("question")
                                .description("Your question")
                                .type(ApplicationCommandOption.Type.STRING.getValue())
                                .required(true)
                                .build())
                        .build())
                .addOption(ApplicationCommandOptionData.builder()
                        .name("status")
                        .description("Show agent health")
                        .type(ApplicationCommandOption.Type.SUB_COMMAND.getValue())
                        .build())
                .addOption(ApplicationCommandOptionData.builder()
                        .name("verbose")
                        .description("Cycle how much tool activity this chat sees")
                        .type(ApplicationCommandOption.Type.SUB_COMMAND.getValue())
                        .build())
                .addOption(ApplicationCommandOptionData.builder()
                        .name("help")
                        .description("Show usage info")
                        .type(ApplicationCommandOption.Type.SUB_COMMAND.getValue())
                        .build())
                .build();
        ApplicationCommandRequest note = ApplicationCommandRequest.builder()
                .name("note")
                .description("Send a note to a background crew or worker")
                .addOption(ApplicationCommandOptionData.builder()
                        .name("crew")
                        .description("The crew id")
                        .type(ApplicationCommandOption.Type.STRING.getValue())
                        .required(true)
                        .build())
                .addOption(ApplicationCommandOptionData.builder()
                        .name("text")
                        .description("The note")
                        .type(ApplicationCommandOption.Type.STRING.getValue())
                        .required(true)
                        .build())
                .addOption(ApplicationCommandOptionData.builder()
                        .name("worker")
                        .description("Optional worker name")
                        .type(ApplicationCommandOption.Type.STRING.getValue())
                        .required(false)
                        .build())
                .build();
        return List.of(qlawkus, decisionCommand("approve", "Approve a pending request"),
                decisionCommand("deny", "Deny a pending request"), crewCommand(), note, resetCommand());
    }

    private static ApplicationCommandRequest decisionCommand(String name, String description) {
        return ApplicationCommandRequest.builder()
                .name(name)
                .description(description)
                .addOption(ApplicationCommandOptionData.builder()
                        .name("id")
                        .description("The request id")
                        .type(ApplicationCommandOption.Type.STRING.getValue())
                        .required(true)
                        .autocomplete(true)
                        .build())
                .build();
    }

    private static ApplicationCommandRequest resetCommand() {
        return ApplicationCommandRequest.builder()
                .name("reset")
                .description("Clear this conversation's context and start fresh")
                .build();
    }

    private static ApplicationCommandRequest crewCommand() {
        return ApplicationCommandRequest.builder()
                .name("crew")
                .description("Your crews of background workers")
                .addOption(ApplicationCommandOptionData.builder()
                        .name("status")
                        .description("Ask the agent for the status of its crews")
                        .type(ApplicationCommandOption.Type.SUB_COMMAND.getValue())
                        .build())
                .build();
    }
}
