package dev.omatheusmesmo.qlawkus.messaging.tts;

import static dev.omatheusmesmo.qlawkus.messaging.tts.OpusFixtures.packet;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class OggOpusWriterTest {

    private static final int RIVA_TOTAL_SAMPLES = 141_120;
    private static final int BOS = 0x02;
    private static final int EOS = 0x04;
    private static final int CONTINUED = 0x01;
    private static final byte[] OPUS_HEAD_MONO_48K = {
            'O', 'p', 'u', 's', 'H', 'e', 'a', 'd', 1, 1, 0, 0, (byte) 0x80, (byte) 0xBB, 0, 0, 0, 0, 0 };

    @Test
    void putsTheOpusHeadAndTheTagsOnTheirOwnLeadingPages() {
        List<Page> pages = readPages(OggOpusWriter.write(riva()));

        assertEquals(BOS, pages.get(0).flags() & BOS);
        assertArrayEquals(OPUS_HEAD_MONO_48K, pages.get(0).completed().get(0));
        assertEquals(1, pages.get(0).completed().size());
        assertEquals(0, pages.get(1).flags() & BOS);
        assertEquals(0L, pages.get(1).granule());
        assertEquals("OpusTags", new String(pages.get(1).completed().get(0), 0, 8, StandardCharsets.US_ASCII));
        assertEquals(1, pages.get(1).completed().size());
    }

    @Test
    void endsTheStreamWithAnEosPageWhoseGranuleCountsEverySample() {
        List<Page> pages = readPages(OggOpusWriter.write(riva()));

        Page last = pages.get(pages.size() - 1);
        assertEquals(EOS, last.flags() & EOS);
        assertEquals(RIVA_TOTAL_SAMPLES, last.granule());
        for (Page page : pages.subList(0, pages.size() - 1)) {
            assertEquals(0, page.flags() & EOS);
        }
    }

    @Test
    void grantsEachAudioPageTheSamplesOfThePacketsThatEndOnIt() {
        List<Page> pages = readPages(OggOpusWriter.write(riva()));

        long running = 0;
        for (Page page : pages.subList(2, pages.size())) {
            for (byte[] packet : page.completed()) {
                running += OpusToc.samplesAt48kHz(packet);
            }
            assertEquals(page.completed().isEmpty() ? -1L : running, page.granule());
        }
    }

    @Test
    void writesPagesWithValidChecksumsAndConsecutiveSequenceNumbers() {
        List<Page> pages = readPages(OggOpusWriter.write(riva()));

        for (int i = 0; i < pages.size(); i++) {
            assertTrue(pages.get(i).crcValid(), "page " + i);
            assertEquals(i, pages.get(i).sequence());
            assertEquals(pages.get(0).serial(), pages.get(i).serial());
        }
    }

    @Test
    void roundTripsEveryPacketEvenOneThatSpansSeveralPages() {
        byte[] large = new byte[70_000];
        Arrays.fill(large, (byte) 0x5A);
        large[0] = 0x00;
        List<byte[]> packets = new ArrayList<>(riva());
        packets.add(20, large);

        List<Page> pages = readPages(OggOpusWriter.write(packets));

        List<byte[]> audio = pages.subList(2, pages.size()).stream()
                .flatMap(page -> page.completed().stream())
                .toList();
        assertEquals(packets.size(), audio.size());
        for (int i = 0; i < packets.size(); i++) {
            assertArrayEquals(packets.get(i), audio.get(i), "packet " + i);
        }
        assertTrue(pages.stream().anyMatch(page -> (page.flags() & CONTINUED) != 0));
    }

    @Test
    void declaresTheChannelCountOfTheTocInTheOpusHead() {
        byte[] stereo = packet(0x04, 0x01);

        List<Page> pages = readPages(OggOpusWriter.write(List.of(stereo)));

        assertEquals(2, pages.get(0).completed().get(0)[9]);
    }

    private static List<byte[]> riva() {
        return LengthPrefixedOpus.parse(OpusFixtures.rivaRecords());
    }

    private record Page(int flags, long granule, int serial, int sequence, boolean crcValid, List<byte[]> completed) {
    }

    private static List<Page> readPages(byte[] ogg) {
        List<Page> pages = new ArrayList<>();
        ByteArrayOutputStream partial = new ByteArrayOutputStream();
        int pos = 0;
        while (pos < ogg.length) {
            assertEquals("OggS", new String(ogg, pos, 4, StandardCharsets.US_ASCII));
            int flags = ogg[pos + 5] & 0xFF;
            long granule = littleEndian(ogg, pos + 6, 8);
            int serial = (int) littleEndian(ogg, pos + 14, 4);
            int sequence = (int) littleEndian(ogg, pos + 18, 4);
            long storedCrc = littleEndian(ogg, pos + 22, 4);
            int segments = ogg[pos + 26] & 0xFF;
            int dataStart = pos + 27 + segments;
            int end = dataStart;
            for (int i = 0; i < segments; i++) {
                end += ogg[pos + 27 + i] & 0xFF;
            }
            byte[] page = Arrays.copyOfRange(ogg, pos, end);
            Arrays.fill(page, 22, 26, (byte) 0);
            List<byte[]> completed = new ArrayList<>();
            int cursor = dataStart;
            for (int i = 0; i < segments; i++) {
                int lacing = ogg[pos + 27 + i] & 0xFF;
                partial.write(ogg, cursor, lacing);
                cursor += lacing;
                if (lacing < 255) {
                    completed.add(partial.toByteArray());
                    partial.reset();
                }
            }
            pages.add(new Page(flags, granule, serial, sequence, bitwiseCrc(page) == storedCrc, completed));
            pos = end;
        }
        return pages;
    }

    private static long littleEndian(byte[] bytes, int offset, int length) {
        long value = 0;
        for (int i = length - 1; i >= 0; i--) {
            value = (value << 8) | (bytes[offset + i] & 0xFF);
        }
        return value;
    }

    private static long bitwiseCrc(byte[] data) {
        long crc = 0;
        for (byte b : data) {
            crc ^= ((long) (b & 0xFF)) << 24;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 0x80000000L) != 0 ? ((crc << 1) ^ 0x04C11DB7L) & 0xFFFFFFFFL : (crc << 1) & 0xFFFFFFFFL;
            }
        }
        return crc;
    }
}
