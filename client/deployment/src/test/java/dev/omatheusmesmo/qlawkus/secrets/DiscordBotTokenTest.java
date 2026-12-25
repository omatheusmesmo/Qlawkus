package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DiscordBotTokenTest {

    // thrillhousebot:allow-secret synthetic test token matching bot token shape, never a real credential
    private static final String VALID_TOKEN = "MTIzNDU2Nzg5MDEyMzQ1Njcx" + ".Yz9hYw." + "abcdefghijklmnopqrstuvwxyz";
    // thrillhousebot:allow-secret synthetic test token matching longer bot token signature, never a real credential
    private static final String LONG_SIGNATURE_TOKEN = "MTIzNDU2Nzg5MDEyMzQ1Njcx" + ".Yz9hYw."
            + "abcdefghijklmnopqrstuvwxyz123456789012";

    @Test
    void acceptsTokensWhoseFirstSegmentDecodesToASnowflake() {
        assertTrue(DiscordBotToken.isValid(VALID_TOKEN));
        assertTrue(DiscordBotToken.isValid(LONG_SIGNATURE_TOKEN));
    }

    @Test
    void rejectsClientSecretsBlankValuesAndNonSnowflakeTokens() {
        assertFalse(DiscordBotToken.isValid(null));
        assertFalse(DiscordBotToken.isValid(""));
        assertFalse(DiscordBotToken.isValid("   "));
        assertFalse(DiscordBotToken.isValid("not-a-valid-token"));
        assertFalse(
                DiscordBotToken.isValid("abcdefghijklmnopqrstuvwxyz.ABCDEFGHIJKLMNOPQRSTUVWXYZ.12345678901234567890123456"));
        assertFalse(DiscordBotToken.isValid(VALID_TOKEN + " "));
        assertFalse(DiscordBotToken.isValid("MTIzNDU2Nzg5MDEyMzQ1Njcx.Yz9hYw"));
        assertFalse(DiscordBotToken.isValid("MTIzNDU2Nzg5MDEyMzQ1Njc=.Yz9hYw.abcdefghijklmnopqrstuvwxyz"));
        assertFalse(DiscordBotToken.isValid("MTIzNDU2Nzg5MDEyMzQ1Njcx.Yz9hYw.abcdefghijklmnopqrstuvwxyz.extra"));
    }
}
