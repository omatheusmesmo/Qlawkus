package dev.omatheusmesmo.qlawkus.messaging.card;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingProvider;
import dev.omatheusmesmo.qlawkus.messaging.MessagingResponse;
import io.smallrye.mutiny.Uni;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MessagingProviderCardDefaultsTest {

    private static final MessageCard APPROVAL = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU,
                    "Approval needed")
            .line(new OwnedText("Run the build."))
            .action(new CardAction("Approve", "qa:approve:7f3a", "/approve 7f3a", CardTone.POSITIVE))
            .action(new CardAction("Deny", "qa:deny:7f3a", "/deny 7f3a", CardTone.NEGATIVE))
            .build();

    private static final class TextOnlyProvider implements MessagingProvider {

        final List<String> sent = new ArrayList<>();

        @Override
        public String providerId() {
            return "fake";
        }

        @Override
        public MessagingFormat supportedFormat() {
            return MessagingFormat.PLAIN_TEXT;
        }

        @Override
        public Uni<MessagingResponse> receive(MessagingMessage message) {
            return Uni.createFrom().nullItem();
        }

        @Override
        public Uni<Void> send(String chatId, String text) {
            sent.add(chatId + ": " + text);
            return Uni.createFrom().voidItem();
        }
    }

    @Test
    void adapterThatDoesNotOverrideSendCardSendsTheTextFallbackWithTheCommands() {
        TextOnlyProvider provider = new TextOnlyProvider();

        Optional<String> ref = provider.sendCard("42", APPROVAL).await().indefinitely();

        assertEquals(List.of("42: ◆ Approval needed\nRun the build.\nReply /approve or /deny followed by 7f3a."),
                provider.sent);
        assertTrue(ref.isEmpty());
    }

    @Test
    void updateCardWithoutNativeEditsSendsTheCardAsANewTextMessage() {
        TextOnlyProvider provider = new TextOnlyProvider();

        Optional<String> ref = provider.updateCard("42", "991", APPROVAL).await().indefinitely();

        assertEquals(1, provider.sent.size());
        assertTrue(provider.sent.get(0).startsWith("42: ◆ Approval needed"));
        assertTrue(ref.isEmpty());
    }
}
