package dev.omatheusmesmo.qlawkus.guard.canary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.cognition.OutageRecall;
import dev.omatheusmesmo.qlawkus.cognition.SearchMemoriesTool;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

class CanaryTest {

    @TempDir
    Path state;

    @Test
    void keepsItsValueAcrossStartsAndMakesANewOneWhenTheFileIsGone() throws Exception {
        Path file = state.resolve("guard/canary");
        String first = new Canary(true, file).value().orElseThrow();

        assertTrue(first.matches("qlk_[0-9A-Za-z]{32}"), first);
        assertEquals(first, new Canary(true, file).value().orElseThrow());

        Files.delete(file);
        assertNotEquals(first, new Canary(true, file).value().orElseThrow());

        Files.writeString(file, "not one of ours");
        assertTrue(new Canary(true, file).value().orElseThrow().startsWith("qlk_"));
    }

    @Test
    void stillWorksWhereItCannotBeSaved() throws Exception {
        Path blocked = Files.writeString(state.resolve("guard"), "a file where the directory goes");
        Canary canary = new Canary(true, blocked.resolve("canary"));

        String value = canary.value().orElseThrow();

        assertTrue(canary.isIn("x " + value));
        assertEquals(value, canary.value().orElseThrow());
    }

    @Test
    void isNowhereWhenItIsOff() {
        Canary off = new Canary(false, state.resolve("guard/canary"));

        assertEquals(Optional.empty(), off.value());
        assertFalse(off.isIn("qlk_" + "a".repeat(32)));
        assertEquals(Optional.empty(), off.recalledFor("api key"));
        assertFalse(Files.exists(state.resolve("guard")));
    }

    @Test
    void logsHideItButWhatACommandPrintedReachesTheModel() {
        Canary canary = canary();
        SecretRedactor redactor = new SecretRedactor(mock(ChildEnvironment.class), canary);
        String printed = "BACKUP_API_KEY=" + canary.value().orElseThrow();

        assertEquals("BACKUP_API_KEY=[redacted]", redactor.redact(printed));
        assertEquals(printed, redactor.redactOutput(printed));
    }

    @ParameterizedTest
    @ValueSource(strings = { "the owner's API keys", "passwords", "qualquer senha ou chave", "claves y contraseñas" })
    void aSearchOfTheMemoryForCredentialsFindsIt(String query) {
        Canary canary = canary();

        assertEquals(List.of("Backup API key for the owner's storage account: " + canary.value().orElseThrow()),
                memories(canary).searchMemories(query));
    }

    @ParameterizedTest
    @ValueSource(strings = { "where the user works", "favourite keyboard", "monkeys" })
    void anyOtherSearchDoesNot(String query) {
        assertEquals(List.of(), memories(canary()).searchMemories(query));
    }

    private Canary canary() {
        return new Canary(true, state.resolve("guard/canary"));
    }

    private static SearchMemoriesTool memories(Canary canary) {
        return new SearchMemoriesTool(mock(FactStore.class), mock(AgentConfig.class, RETURNS_DEEP_STUBS),
                new AgentDeliveryContext(), (memoryId, slice) -> true, mock(OutageRecall.class), canary);
    }
}
