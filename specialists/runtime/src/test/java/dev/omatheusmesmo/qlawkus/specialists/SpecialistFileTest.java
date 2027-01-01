package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SpecialistFileTest {

    @Test
    void shippedRoleIsOnByDefaultUnlessMarkedOff() {
        var implicit = SpecialistFile.parse(role(""));
        assertTrue(implicit.enabledByDefault());

        var explicitOn = SpecialistFile.parse(role("default: on\n"));
        assertTrue(explicitOn.enabledByDefault());

        var explicitOff = SpecialistFile.parse(role("default: off\n"));
        assertFalse(explicitOff.enabledByDefault());
    }

    @ParameterizedTest
    @ValueSource(strings = { "maybe", "true", "false", "1", "[]", "''" })
    void unknownValueOfDefaultIsRefused(String value) {
        var refusal = assertThrows(IllegalArgumentException.class,
                () -> SpecialistFile.parse(role("default: " + value + "\n")));

        assertTrue(refusal.getMessage().contains("default"), refusal.getMessage());
        assertFalse(refusal.getMessage().contains("maybe"), refusal.getMessage());
    }

    @Test
    void readFromAnotherAgentKeepsDefaultAsAnIgnoredKey() {
        var file = SpecialistFile.read(role("default: off\n"));

        assertFalse(file.enabledByDefault());
        assertEquals(List.of("area", "default"), file.otherKeys());
    }

    private static String role(String extra) {
        return """
                ---
                name: risk-review
                description: Finds risks in text
                area: Everyday
                %s---
                Read the text and list each risk.
                """.formatted(extra);
    }
}
