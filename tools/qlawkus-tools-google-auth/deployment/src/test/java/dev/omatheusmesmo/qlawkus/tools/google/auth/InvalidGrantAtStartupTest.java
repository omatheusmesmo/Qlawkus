package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.client.WireMock;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.agroal.api.AgroalDataSource;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A refresh token that Google rejects must not stop the agent from starting, also when looking up the
 * owner's chat for the notice reads a database other than the Google one.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(VaultRenewalProfile.class)
class InvalidGrantAtStartupTest {

    @Singleton
    static class SentNotices {
        final List<String> chats = new CopyOnWriteArrayList<>();

        void onNotice(@ObservesAsync WorkflowResultReadyEvent event) {
            chats.add(event.chatId());
        }
    }

    @Inject
    SentNotices sent;

    WireMock wiremock;

    @Inject
    CredentialVaultService vault;

    @Inject
    AgroalDataSource mainDatabase;

    @InjectMock
    OwnerChatDirectory ownerChats;

    @BeforeEach
    void storeACredentialThatGoogleRejects() {
        sent.chats.clear();
        wiremock.resetToDefaultMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.aResponse().withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_grant\"}")));
        QuarkusTransaction.requiringNew().run(() -> {
            GoogleCredential.deleteAll();
            GoogleCredential credential = new GoogleCredential();
            credential.provider = "google";
            credential.encryptedRefreshToken = new AesEncryptor("passphrase-renewal").encrypt("revoked-token");
            credential.persist();
        });
    }

    @Test
    void startsAndRecordsTheRefusalWhenTheOwnerChatLivesInAnotherDatabase() {
        when(ownerChats.mostRecent()).thenAnswer(call -> readFromTheMainDatabase());

        assertDoesNotThrow(() -> vault.onStartup(new StartupEvent()));

        assertTrue(vault.reauthorizationRequired());
        Awaitility.await().until(() -> sent.chats.equals(List.of("4242")));
    }

    @Test
    void startsAndRecordsTheRefusalWhenTheNoticeCannotBeSent() {
        when(ownerChats.mostRecent()).thenThrow(new IllegalStateException("chat store unavailable"));

        assertDoesNotThrow(() -> vault.onStartup(new StartupEvent()));

        assertTrue(vault.reauthorizationRequired());
    }

    private Optional<OwnerChat> readFromTheMainDatabase() {
        try (Connection connection = mainDatabase.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("select 1");
        } catch (SQLException swallowedLikeTheStoreDoes) {
            return Optional.empty();
        }
        return Optional.of(new OwnerChat("telegram", "4242", Instant.now()));
    }
}
