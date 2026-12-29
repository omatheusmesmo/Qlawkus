package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.pg.SoulEntity;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class UpdateSelfStateToolTest {

    @Inject
    @QlawTool
    UpdateSelfStateTool updateSelfStateTool;

    @AfterEach
    @Transactional
    void resetSoul() {
        SoulResetHelper.resetToDefaults();
    }

    @Test
    @Transactional
    void updateCurrentState_persistsNewState() {
        String newState = "Reviewing pull requests at " + System.currentTimeMillis();

        String result = updateSelfStateTool.updateCurrentState(newState);

        assertTrue(result.contains("Current state updated"));
        SoulEntity soul = SoulEntity.findSoul();
        assertEquals(newState, soul.currentState);
    }

    @Test
    @Transactional
    void updateMood_persistsValidMood() {
        String result = updateSelfStateTool.updateMood("CURIOUS");

        assertTrue(result.contains("Mood updated to: CURIOUS"));
        SoulEntity soul = SoulEntity.findSoul();
        assertEquals(Mood.CURIOUS, soul.mood);
    }

    @Test
    @Transactional
    void updateMood_rejectsInvalidMood() {
        String result = updateSelfStateTool.updateMood("INVALID");

        assertTrue(result.contains("Invalid mood: INVALID"));
        assertTrue(result.contains("FOCUSED, CURIOUS, ALERT"));
    }

    @Test
    @Transactional
    void updateCoreIdentity_persistsNewIdentity() {
        String newIdentity = "I am a test identity at " + System.currentTimeMillis();

        String result = updateSelfStateTool.updateCoreIdentity(newIdentity);

        assertEquals("Core identity updated.", result);
        SoulEntity soul = SoulEntity.findSoul();
        assertEquals(newIdentity, soul.coreIdentity);
    }

    @Test
    @Transactional
    void updateName_persistsNewName() {
        String newName = "TestAgent" + System.currentTimeMillis();

        String result = updateSelfStateTool.updateName(newName);

        assertTrue(result.contains("Name updated to: " + newName));
        SoulEntity soul = SoulEntity.findSoul();
        assertEquals(newName, soul.name);
    }

    @Test
    @Transactional
    void updateMood_isCaseInsensitive() {
        String result = updateSelfStateTool.updateMood("playful");

        assertTrue(result.contains("Mood updated to: PLAYFUL"));
        SoulEntity soul = SoulEntity.findSoul();
        assertEquals(Mood.PLAYFUL, soul.mood);
    }
}
