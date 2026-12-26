package dev.omatheusmesmo.qlawkus.heartbeat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** A change names only what changes, so a pause does not cost the owner their checklist or where alerts go. */
class HeartbeatSettingsTest {

    private final HeartbeatSettings saved = new HeartbeatSettings(true, 30, "Check the backup.\nCheck the mail.", "telegram");

    @Test
    void aPauseKeepsTheRest() {
        assertEquals(new HeartbeatSettings(false, 30, saved.prompt(), "telegram"), saved.with(false, null, null, null));
    }

    @Test
    void anotherIntervalKeepsTheRest() {
        assertEquals(new HeartbeatSettings(true, 120, saved.prompt(), "telegram"), saved.with(null, 120, null, " "));
    }

    @Test
    void aBlankChecklistIsNotAChange() {
        assertEquals(saved, saved.with(null, null, " ", null));
    }

    @Test
    void aNewChecklistReplacesTheSavedOne() {
        assertEquals(new HeartbeatSettings(true, 30, "Check the disk.", "telegram"),
                saved.with(null, null, "Check the disk.", null));
    }

    @Test
    void localStopsTheNotices() {
        assertEquals(new HeartbeatSettings(true, 30, saved.prompt(), null), saved.with(null, null, null, "Local"));
        assertEquals(new HeartbeatSettings(true, 30, saved.prompt(), "discord"), saved.with(null, null, null, "discord"));
    }
}
