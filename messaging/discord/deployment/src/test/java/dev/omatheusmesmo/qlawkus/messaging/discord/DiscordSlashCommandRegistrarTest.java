package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.command.ApplicationCommandOption;
import discord4j.discordjson.json.ApplicationCommandData;
import discord4j.discordjson.json.ApplicationCommandOptionData;
import discord4j.discordjson.json.ApplicationCommandRequest;
import discord4j.rest.RestClient;
import discord4j.rest.service.ApplicationService;
import reactor.core.publisher.Mono;

class DiscordSlashCommandRegistrarTest {

    private final DiscordSlashCommandRegistrar registrar = new DiscordSlashCommandRegistrar();

    @Test
    void theCatalogKeepsQlawkusAndAddsApproveDenyAndCrew() {
        List<String> names = DiscordSlashCommandRegistrar.commands().stream()
                .map(ApplicationCommandRequest::name).toList();

        assertEquals(List.of("qlawkus", "approve", "deny", "crew", "note", "retry", "reset", "pause"), names);
    }

    @Test
    void noCommandListsARequiredOptionAfterAnOptionalOne() {
        for (ApplicationCommandRequest command : DiscordSlashCommandRegistrar.commands()) {
            assertRequiredOptionsFirst("/" + command.name(), command.options().toOptional().orElse(List.of()));
        }
    }

    @Test
    void noteTakesTheCrewAndTheTextAndThenTheOptionalWorker() {
        ApplicationCommandRequest note = DiscordSlashCommandRegistrar.commands().stream()
                .filter(command -> "note".equals(command.name())).findFirst().orElseThrow();

        assertEquals(List.of("crew", "text", "worker"),
                note.options().get().stream().map(ApplicationCommandOptionData::name).toList());
    }

    @Test
    void approveAndDenyTakeARequiredAutocompletedIdOption() {
        for (ApplicationCommandRequest command : DiscordSlashCommandRegistrar.commands()) {
            if (!"approve".equals(command.name()) && !"deny".equals(command.name())) {
                continue;
            }
            ApplicationCommandOptionData id = command.options().get().get(0);
            assertEquals("id", id.name());
            assertEquals(ApplicationCommandOption.Type.STRING.getValue(), id.type());
            assertTrue(id.required().get());
            assertTrue(id.autocomplete().get());
        }
    }

    @Test
    void qlawkusCarriesSessionSubcommandsWithinDiscordLimits() {
        ApplicationCommandRequest qlawkus = DiscordSlashCommandRegistrar.commands().stream()
                .filter(command -> "qlawkus".equals(command.name())).findFirst().orElseThrow();
        List<String> subs = qlawkus.options().get().stream()
                .map(ApplicationCommandOptionData::name).toList();
        assertTrue(subs.containsAll(List.of("new", "sessions", "resume", "close", "context")));
        assertTrue(subs.size() <= 25, "Discord allows at most 25 subcommands");
        assertRequiredOptionsFirst("/qlawkus", qlawkus.options().toOptional().orElse(List.of()));
    }

    @Test
    void crewHasAStatusSubcommand() {
        ApplicationCommandRequest crew = DiscordSlashCommandRegistrar.commands().stream()
                .filter(command -> "crew".equals(command.name())).findFirst().orElseThrow();

        ApplicationCommandOptionData status = crew.options().get().get(0);
        assertEquals("status", status.name());
        assertEquals(ApplicationCommandOption.Type.SUB_COMMAND.getValue(), status.type());
    }

    @Test
    void everyCommandIsRegisteredInTheGuildWhenOneIsConfigured() {
        ApplicationService service = mock(ApplicationService.class);
        when(service.createGuildApplicationCommand(anyLong(), anyLong(), any()))
                .thenReturn(Mono.just(mock(ApplicationCommandData.class)));

        registrar.register(gatewayWith(service), "1", Optional.of("2"));

        ArgumentCaptor<ApplicationCommandRequest> sent = ArgumentCaptor.forClass(ApplicationCommandRequest.class);
        verify(service, times(8)).createGuildApplicationCommand(eq(1L), eq(2L), sent.capture());
        assertEquals(List.of("qlawkus", "approve", "deny", "crew", "note", "retry", "reset", "pause"),
                sent.getAllValues().stream().map(ApplicationCommandRequest::name).toList());
    }

    @Test
    void everyCommandIsRegisteredGloballyWithoutAGuild() {
        ApplicationService service = mock(ApplicationService.class);
        when(service.createGlobalApplicationCommand(anyLong(), any()))
                .thenReturn(Mono.just(mock(ApplicationCommandData.class)));

        registrar.register(gatewayWith(service), "1", Optional.empty());

        ArgumentCaptor<ApplicationCommandRequest> sent = ArgumentCaptor.forClass(ApplicationCommandRequest.class);
        verify(service, times(8)).createGlobalApplicationCommand(eq(1L), sent.capture());
        assertEquals(List.of("qlawkus", "approve", "deny", "crew", "note", "retry", "reset", "pause"),
                sent.getAllValues().stream().map(ApplicationCommandRequest::name).toList());
    }

    /**
     * Discord refuses a command whose required option follows an optional one (HTTP 400, code 50035,
     * APPLICATION_COMMAND_OPTIONS_REQUIRED_INVALID), so the command is never registered.
     */
    private static void assertRequiredOptionsFirst(String path, List<ApplicationCommandOptionData> options) {
        boolean optionalSeen = false;
        for (ApplicationCommandOptionData option : options) {
            boolean required = option.required().toOptional().orElse(false);
            assertTrue(!required || !optionalSeen,
                    path + " lists the required option " + option.name() + " after an optional one");
            optionalSeen |= !required;
            assertRequiredOptionsFirst(path + " " + option.name(), option.options().toOptional().orElse(List.of()));
        }
    }

    private static GatewayDiscordClient gatewayWith(ApplicationService service) {
        GatewayDiscordClient gateway = mock(GatewayDiscordClient.class);
        RestClient rest = mock(RestClient.class);
        when(gateway.getRestClient()).thenReturn(rest);
        when(rest.getApplicationService()).thenReturn(service);
        return gateway;
    }
}
