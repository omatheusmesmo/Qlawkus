package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class ConversationTokensTest {

    private static final String CONVERSATION = "task-0f8e2a6c";

    private final ConversationTokens tokens = new ConversationTokens();

    @Test
    void aTokenResolvesBackToItsConversationWithoutContainingIt() {
        String token = tokens.newToken();
        tokens.bind(token, CONVERSATION);

        assertEquals(Optional.of(CONVERSATION), tokens.conversationOf(token));
        assertFalse(token.contains(CONVERSATION));
        assertFalse(tokens.newToken().equals(token));
    }

    @Test
    void anUnstorableOrMissingConversationIssuesNothingAndAnUnknownTokenResolvesToNothing() {
        String unbound = tokens.newToken();
        tokens.bind(unbound, null);
        tokens.bind(tokens.newToken(), "qlawkus-shared';rm -rf ~;'");
        assertEquals(Optional.empty(), tokens.conversationOf(unbound));
        assertEquals(Optional.empty(), tokens.conversationOf("0123456789abcdef"));
        assertEquals(Optional.empty(), tokens.conversationOf(null));
    }

    @Test
    void theOldestTokensAreForgottenBeyondTheBound() {
        String oldest = tokens.newToken();
        tokens.bind(oldest, CONVERSATION);
        for (int i = 0; i < ConversationTokens.MAX_TOKENS; i++) {
            tokens.bind(tokens.newToken(), CONVERSATION);
        }

        assertTrue(tokens.conversationOf(oldest).isEmpty());
    }

    @Test
    void theExportStatementCarriesOnlyTheToken() {
        assertEquals("export QLAWKUS_CONVERSATION_TOKEN='abc123'; ", ConversationTokens.exportStatement("abc123"));
    }
}
