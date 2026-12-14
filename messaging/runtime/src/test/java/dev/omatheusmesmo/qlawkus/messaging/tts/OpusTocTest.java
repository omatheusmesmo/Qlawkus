package dev.omatheusmesmo.qlawkus.messaging.tts;

import static dev.omatheusmesmo.qlawkus.messaging.tts.OpusFixtures.packet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class OpusTocTest {

    @Test
    void countsTheFramesOfAMultiFramePacketFromItsFrameCountByte() {
        assertEquals(2880, OpusToc.samplesAt48kHz(packet(0xFB, 0x03)));
        assertEquals(2880, OpusToc.samplesAt48kHz(packet(0x7B, 0x03)));
        assertEquals(2880, OpusToc.samplesAt48kHz(packet(0xFB, 0xC3)));
    }

    @Test
    void readsTheFrameDurationOfTheTocConfiguration() {
        assertEquals(480, OpusToc.samplesAt48kHz(packet(0x00)));
        assertEquals(1920, OpusToc.samplesAt48kHz(packet(0xFA)));
        assertEquals(5760, OpusToc.samplesAt48kHz(packet(0x19)));
    }

    @Test
    void rejectsAPacketThatExceedsTheOpusDurationLimit() {
        assertThrows(IllegalStateException.class, () -> OpusToc.samplesAt48kHz(packet(0xFB, 0x07)));
    }

    @Test
    void rejectsAnEmptyPacketAndAMultiFramePacketWithoutAFrameCount() {
        assertThrows(IllegalStateException.class, () -> OpusToc.samplesAt48kHz(new byte[0]));
        assertThrows(IllegalStateException.class, () -> OpusToc.samplesAt48kHz(packet(0x03)));
        assertThrows(IllegalStateException.class, () -> OpusToc.samplesAt48kHz(packet(0xFB, 0x00)));
    }

    @Test
    void readsTheStereoBitOfTheToc() {
        assertEquals(1, OpusToc.channels(packet(0xFB)));
        assertEquals(2, OpusToc.channels(packet(0x04)));
    }
}
