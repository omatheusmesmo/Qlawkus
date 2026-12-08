package dev.omatheusmesmo.qlawkus.messaging.permission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionOverview;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

class PermissionControlCardsTest {

    @Test
    void overviewHasOneKeyboardPerGroupAndPresetButtonsOnTheDefaultCard() {
        PermissionService service = mock(PermissionService.class);
        Map<AccessClass, PermissionOverview.Cell> defaults = cells(PermissionLevel.ALLOW);
        Map<AccessClass, PermissionOverview.Cell> calendar = cells(PermissionLevel.ASK);
        when(service.overview()).thenReturn(new PermissionOverview("ask-writes", defaults,
                List.of(new PermissionOverview.Group("calendar", calendar)), Map.of()));

        List<MessageCard> cards = new PermissionControlCards(service).overview();

        assertEquals(2, cards.size());
        MessageCard defaultCard = cards.getFirst();
        assertEquals(CardState.NEEDS_YOU, defaultCard.state());
        assertEquals(9, defaultCard.actions().size());
        assertEquals("Read: allow", defaultCard.actions().getFirst().label());
        assertEquals("calendar", cards.get(1).title().substring("Permissions · ".length()));
        assertEquals(6, cards.get(1).actions().size());
        assertTrue(cards.get(1).actions().stream().noneMatch(action -> action.label().startsWith("Preset:")));

        MessagingMessage command = PermissionCallbacks.toCommand("discord", "channel", "owner",
                defaultCard.actions().getFirst().payload()).orElseThrow();
        assertEquals("/permissions cycle default read", command.text());
    }

    private static Map<AccessClass, PermissionOverview.Cell> cells(PermissionLevel level) {
        Map<AccessClass, PermissionOverview.Cell> cells = new EnumMap<>(AccessClass.class);
        for (AccessClass operation : AccessClass.values()) {
            cells.put(operation, new PermissionOverview.Cell(level, "the default policy", 2));
        }
        return cells;
    }
}
