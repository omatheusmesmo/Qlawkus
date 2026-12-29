package dev.omatheusmesmo.qlawkus.messaging.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

class MessagingAuthServiceTest {

    private MessagingAuthService authService;
    private MessagingAuthConfig config;

    @BeforeEach
    void setUp() {
        config = Mockito.mock(MessagingAuthConfig.class);
        authService = new MessagingAuthService(config);
    }

    @Test
    void isAuthorized_allowedUser_returnsTrue() {
        when(config.allowedUsers()).thenReturn(Map.of("telegram", Optional.of("123456")));
        MessagingMessage msg = MessagingMessage.text("telegram", "chat-1", "123456", "hello");

        assertTrue(authService.isAuthorized(msg));
    }

    @Test
    void isAuthorized_unknownUser_returnsFalse() {
        when(config.allowedUsers()).thenReturn(Map.of("telegram", Optional.of("123456")));
        MessagingMessage msg = MessagingMessage.text("telegram", "chat-1", "999999", "hello");

        assertFalse(authService.isAuthorized(msg));
    }

    @Test
    void isAuthorized_noAllowlistForProvider_deniesEveryUser() {
        when(config.allowedUsers()).thenReturn(Map.of());
        MessagingMessage msg = MessagingMessage.text("telegram", "chat-1", "123456", "hello");

        assertFalse(authService.isAuthorized(msg));
    }

    @Test
    void isAuthorized_absentValue_deniesEveryUser() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.empty()));
        MessagingMessage msg = MessagingMessage.text("discord", "ch", "user-a", "hi");

        assertFalse(authService.isAuthorized(msg));
    }

    @Test
    void isAuthorized_emptyList_deniesEveryUser() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of("")));
        MessagingMessage msg = MessagingMessage.text("discord", "ch", "user-a", "hi");

        assertFalse(authService.isAuthorized(msg));
    }

    @Test
    void isAuthorized_listOfBlankEntries_deniesEveryUser() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of(",  ")));
        MessagingMessage msg = MessagingMessage.text("discord", "ch", "user-a", "hi");

        assertFalse(authService.isAuthorized(msg));
    }

    @Test
    void isAuthorized_multipleAllowedUsers_correctlyMatches() {
        when(config.allowedUsers()).thenReturn(
                Map.of("discord", Optional.of("user-a,user-b,user-c")));
        MessagingMessage allowed = MessagingMessage.text("discord", "ch", "user-b", "hi");
        MessagingMessage denied = MessagingMessage.text("discord", "ch", "user-x", "hi");

        assertTrue(authService.isAuthorized(allowed));
        assertFalse(authService.isAuthorized(denied));
    }

    @Test
    void isAuthorized_providerNotConfigured_deniesEveryUser() {
        when(config.allowedUsers()).thenReturn(Map.of("telegram", Optional.of("123456")));
        MessagingMessage msg = MessagingMessage.text("slack", "ch", "123456", "hi");

        assertFalse(authService.isAuthorized(msg));
    }

    @Test
    void isAuthorized_wildcardEntry_allowsAnyUser() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of("*")));
        MessagingMessage anyUser = MessagingMessage.text("discord", "ch", "random-user-id", "hi");

        assertTrue(authService.isAuthorized(anyUser));
    }

    @Test
    void isAuthorized_escapedComma_preservesConfigListSyntax() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of("user\\,one,user-two")));
        assertTrue(authService.isAuthorized(MessagingMessage.text("discord", "ch", "user,one", "hi")));
        assertFalse(authService.isAuthorized(MessagingMessage.text("discord", "ch", "user", "hi")));
    }

    @Test
    void isAuthorized_whitespaceInId_preservesExactMatching() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of(" user-a,user-b")));
        assertTrue(authService.isAuthorized(MessagingMessage.text("discord", "ch", " user-a", "hi")));
        assertFalse(authService.isAuthorized(MessagingMessage.text("discord", "ch", "user-a", "hi")));
    }

    @Test
    void isGuest_senderLetInByTheWildcardNextToNamedUsers() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of("owner-id,*")));

        assertTrue(authService.isGuest(MessagingMessage.text("discord", "ch", "someone", "hi")));
        assertTrue(authService.isGuest(MessagingMessage.text("discord", "ch", null, "hi")));
        assertFalse(authService.isGuest(MessagingMessage.text("discord", "ch", "owner-id", "hi")));
    }

    @Test
    void isGuest_isFalseWhenTheListDoesNotTellPeopleApart() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of("*"), "telegram", Optional.of("a,b")));

        assertFalse(authService.isGuest(MessagingMessage.text("discord", "ch", "someone", "hi")));
        assertFalse(authService.isGuest(MessagingMessage.text("telegram", "ch", "b", "hi")));
    }

    @Test
    void mayCommand_onlySomeoneTheListNamesUnlessItNamesNobody() {
        when(config.allowedUsers()).thenReturn(Map.of("discord", Optional.of("owner-id,*"), "telegram", Optional.of("*"),
                "slack", Optional.of("a,b")));

        assertTrue(authService.mayCommand(MessagingMessage.text("discord", "ch", "owner-id", "/reset")));
        assertFalse(authService.mayCommand(MessagingMessage.text("discord", "ch", "someone", "/reset")));
        assertTrue(authService.mayCommand(MessagingMessage.text("telegram", "ch", "someone", "/reset")));
        assertTrue(authService.mayCommand(MessagingMessage.text("slack", "ch", "b", "/reset")));
        assertFalse(authService.mayCommand(MessagingMessage.text("slack", "ch", "someone", "/reset")));
    }
}
