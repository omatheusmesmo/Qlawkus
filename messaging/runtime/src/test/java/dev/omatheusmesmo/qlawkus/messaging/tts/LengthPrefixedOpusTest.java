package dev.omatheusmesmo.qlawkus.messaging.tts;

import static dev.omatheusmesmo.qlawkus.messaging.tts.OpusFixtures.packet;
import static dev.omatheusmesmo.qlawkus.messaging.tts.OpusFixtures.records;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class LengthPrefixedOpusTest {

    @Test
    void splitsTheRivaFixtureIntoItsRecordsAndConsumesEveryByte() {
        byte[] body = OpusFixtures.rivaRecords();

        List<byte[]> packets = LengthPrefixedOpus.parse(body);

        assertEquals(49, packets.size());
        assertEquals(body.length - 4 * packets.size(), packets.stream().mapToInt(packet -> packet.length).sum());
    }

    @Test
    void readsEachRecordAsOneWholePacketInOrder() {
        byte[] first = packet(0xFB, 0x03, 1, 2, 3);
        byte[] second = packet(0x7B, 0x01, 9);

        List<byte[]> packets = LengthPrefixedOpus.parse(records(first, second));

        assertEquals(2, packets.size());
        assertArrayEquals(first, packets.get(0));
        assertArrayEquals(second, packets.get(1));
    }

    @Test
    void rejectsARecordThatIsCutShort() {
        byte[] truncated = records(packet(0xFB, 0x03, 1, 2, 3));
        byte[] cut = Arrays.copyOf(truncated, truncated.length - 1);

        assertThrows(IllegalStateException.class, () -> LengthPrefixedOpus.parse(cut));
    }

    @Test
    void rejectsAZeroLengthRecord() {
        assertThrows(IllegalStateException.class, () -> LengthPrefixedOpus.parse(new byte[] { 0, 0, 0, 0 }));
    }

    @Test
    void rejectsTrailingBytesThatDoNotFormARecord() {
        byte[] body = records(packet(0xFB, 0x03, 1, 2, 3));
        byte[] withTail = Arrays.copyOf(body, body.length + 2);

        assertThrows(IllegalStateException.class, () -> LengthPrefixedOpus.parse(withTail));
    }

    @Test
    void rejectsAnEmptyOrMissingBody() {
        assertThrows(IllegalStateException.class, () -> LengthPrefixedOpus.parse(new byte[0]));
        assertThrows(IllegalStateException.class, () -> LengthPrefixedOpus.parse(null));
    }

    @Test
    void rejectsARecordWhosePacketIsNotOpus() {
        assertThrows(IllegalStateException.class, () -> LengthPrefixedOpus.parse(records(packet(0x03))));
    }
}
