package dev.omatheusmesmo.qlawkus.messaging.permission;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionOverview;
import dev.omatheusmesmo.qlawkus.permission.PermissionPresets;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/** Builds one interactive matrix card per group for Telegram and Discord. */
@ApplicationScoped
public class PermissionControlCards {

    private final PermissionService permissions;

    @Inject
    public PermissionControlCards(PermissionService permissions) {
        this.permissions = permissions;
    }

    public List<MessageCard> overview() {
        PermissionOverview overview = permissions.overview();
        List<MessageCard> cards = new ArrayList<>();
        cards.add(groupCard("default", "Operation defaults", overview.defaults(), true));
        overview.groups().forEach(group -> cards.add(groupCard(group.group(), group.group(), group.cells(), false)));
        return List.copyOf(cards);
    }

    private static MessageCard groupCard(String group, String label,
            Map<AccessClass, PermissionOverview.Cell> cells, boolean presets) {
        MessageCard.Builder card = MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU,
                "Permissions · " + label)
                .line(new OwnedText("Tap an operation to cycle its live value: allow → ask → deny → allow."))
                .line(new OwnedText("Tightening applies now. Loosening waits for the owner's confirmation."));
        if (presets) {
            card.line(new OwnedText("Preset buttons replace runtime overrides."));
        } else {
            card.line(new OwnedText("Use /permissions for operation defaults and presets."));
        }
        for (AccessClass operation : AccessClass.values()) {
            PermissionOverview.Cell cell = cells.get(operation);
            String operationName = operation.name().toLowerCase(Locale.ROOT);
            PermissionLevel level = cell.level();
            Optional<String> payload = PermissionCallbacks.cellPayload(group, operationName);
            if (payload.isPresent()) {
                String command = "/permissions cycle " + group + " " + operationName;
                card.action(new CardAction(title(operationName) + ": " + level.label(), payload.get(), command,
                        tone(level)));
            }
        }
        if (presets) {
            PermissionPresets.names()
                    .forEach(name -> PermissionCallbacks.presetPayload(name).ifPresent(
                            payload -> card.action(new CardAction("Preset: " + name, payload, "/permissions preset " + name,
                                    CardTone.NEUTRAL))));
        }
        return card.footer("The button reads the current policy when pressed.").build();
    }

    private static String title(String operation) {
        return Character.toUpperCase(operation.charAt(0)) + operation.substring(1);
    }

    private static CardTone tone(PermissionLevel level) {
        return switch (level) {
            case ALLOW -> CardTone.POSITIVE;
            case ASK -> CardTone.NEUTRAL;
            case DENY -> CardTone.NEGATIVE;
        };
    }
}
