package dev.omatheusmesmo.qlawkus.messaging.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

class ApprovalCallbacksTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";

    @Test
    void anApproveButtonBecomesTheTypedApproveCommandFromThePressingUser() {
        Optional<MessagingMessage> command = ApprovalCallbacks.toCommand("telegram", "42", "7",
                ApprovalCallbacks.approve(ID));

        MessagingMessage message = command.orElseThrow();
        assertEquals("/approve " + ID, message.text());
        assertEquals("telegram", message.providerId());
        assertEquals("42", message.chatId());
        assertEquals("7", message.userId(), "the decision belongs to whoever pressed, not to the prompt's addressee");
        assertTrue(ApprovalCommands.isCommand(message.text()));
    }

    @Test
    void aDenyButtonBecomesTheTypedDenyCommand() {
        MessagingMessage message = ApprovalCallbacks.toCommand("discord", "9", "7", ApprovalCallbacks.deny(ID))
                .orElseThrow();

        assertEquals("/deny " + ID, message.text());
    }

    @Test
    void aGrantButtonBecomesTheApproveCommandThatAlsoGrants() {
        MessagingMessage message = ApprovalCallbacks.toCommand("telegram", "42", "7", ApprovalCallbacks.grant(ID))
                .orElseThrow();

        assertEquals("/approve " + ID + " grant", message.text());
        assertEquals("7", message.userId());
        assertTrue(ApprovalCommands.isCommand(message.text()));
    }

    @Test
    void thePayloadFitsTelegramsSixtyFourByteLimit() {
        assertTrue(ApprovalCallbacks.approve(ID).getBytes(StandardCharsets.UTF_8).length <= 64);
        assertTrue(ApprovalCallbacks.deny(ID).getBytes(StandardCharsets.UTF_8).length <= 64);
        assertTrue(ApprovalCallbacks.grant(ID).getBytes(StandardCharsets.UTF_8).length <= 64);
    }

    @Test
    void aPayloadThisFeatureDidNotCreateIsIgnored() {
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", null).isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "").isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "other:approve:" + ID).isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approve").isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approve:" + ID + ":extra").isEmpty());
    }

    @Test
    void aForgedVerbOrIdNeverBecomesACommand() {
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:execute:" + ID).isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approve:short").isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:grant:short").isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approve:" + ID.toUpperCase()).isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approve:" + ID + "\n/deny " + ID).isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approve:../../etc/passwd").isEmpty());
    }

    @Test
    void anApproveAllButtonBecomesTheBatchCommandNamingTheGroupByItsFirstRequest() {
        MessagingMessage message = ApprovalCallbacks.toCommand("telegram", "42", "7",
                ApprovalCards.approveAllPayload(ID)).orElseThrow();

        assertEquals("/approve batch " + ID, message.text());
        assertEquals("7", message.userId());
        assertTrue(ApprovalCommands.isCommand(message.text()));
    }

    @Test
    void aDenyAllButtonBecomesTheBatchDenyCommand() {
        MessagingMessage message = ApprovalCallbacks.toCommand("telegram", "42", "7",
                ApprovalCards.denyAllPayload(ID)).orElseThrow();

        assertEquals("/deny batch " + ID, message.text());
    }

    @Test
    void aForgedBatchPayloadNeverBecomesACommand() {
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approveall:short").isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:approveall:" + ID + ":x").isEmpty());
        assertTrue(ApprovalCallbacks.toCommand("telegram", "42", "7", "qa:denyall:" + ID + "\n/approve " + ID).isEmpty());
    }
}
