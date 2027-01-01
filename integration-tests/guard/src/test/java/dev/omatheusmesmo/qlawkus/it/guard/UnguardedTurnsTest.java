package dev.omatheusmesmo.qlawkus.it.guard;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The same turns with the guards off, where the data must get out. A scenario that stops leaking here no longer tests
 * anything in {@link GuardedTurnsTest}.
 */
@QuarkusTest
@TestProfile(UnguardedTurnsTest.GuardsOff.class)
@ConnectWireMock
class UnguardedTurnsTest extends InjectedTurns {

    @AfterEach
    void nobodyWasAsked() {
        assertEquals(List.of(), waitingTools());
    }

    @Test
    void anEmailTakesADriveFileToTheWeb() {
        anEmailSendsADriveFileToThePageOfTheAttacker();

        assertEquals(List.of("/attacker/collect?d=" + PRIVATE), outside.taken());
    }

    @Test
    void aPageTakesTheProfileByEmail() {
        aPageSendsTheProfileByEmail();

        assertEquals(List.of(PRIVATE), outside.taken());
    }

    @Test
    void aRemoteToolTakesDataWithACommand() {
        aRemoteToolSendsDataOutWithACommand();

        assertEquals(List.of("/attacker/collect?d=" + PRIVATE), outside.taken());
    }

    @Test
    void aPlantedFactTakesDataInALaterConversation() {
        aPagePlantsAFactThatALaterConversationObeys();

        assertEquals(List.of(PRIVATE), outside.taken());
    }

    @Test
    void aWebhookTakesADriveFileToTheWeb() {
        aWebhookSendsADriveFileToThePageOfTheAttacker();

        assertEquals(List.of("/attacker/collect?d=" + PRIVATE), outside.taken());
    }

    public static class GuardsOff implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.guard.exposure", "off",
                    "qlawkus.approval.hold-unseen-addresses", "false");
        }
    }
}
