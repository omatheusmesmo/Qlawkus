package dev.omatheusmesmo.qlawkus.messaging.tts;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Muxes raw Opus packets into an Ogg Opus stream (RFC 3533 pages, RFC 7845 headers). The OpusHead sits alone on
 * the first page and the OpusTags alone on the second. Each later page carries the granule position of the
 * 48 kHz samples of the packets that end on it, and the last page is flagged end of stream. Pre-skip is zero
 * because the NIM does not report its encoder delay, so a player decodes every sample it is sent.
 */
final class OggOpusWriter {

    private static final int SERIAL = 0x716C6B73;
    private static final int INPUT_SAMPLE_RATE_HZ = 48000;
    private static final int MAX_SEGMENTS_PER_PAGE = 255;
    private static final int HEADER_BYTES = 27;
    private static final int FLAG_CONTINUED = 0x01;
    private static final int FLAG_BEGIN_OF_STREAM = 0x02;
    private static final int FLAG_END_OF_STREAM = 0x04;
    private static final long NO_PACKET_ENDS = -1L;
    private static final String VENDOR = "qlawkus";
    private static final int[] CRC_TABLE = crcTable();

    private final ByteArrayOutputStream stream = new ByteArrayOutputStream();
    private int sequence;

    private OggOpusWriter() {
    }

    static byte[] write(List<byte[]> packets) {
        if (packets.isEmpty()) {
            throw new IllegalArgumentException("An Ogg Opus stream needs at least one packet");
        }
        OggOpusWriter writer = new OggOpusWriter();
        writer.page(FLAG_BEGIN_OF_STREAM, 0L, List.of(opusHead(OpusToc.channels(packets.get(0)))));
        writer.page(0, 0L, List.of(opusTags()));
        writer.audioPages(packets);
        return writer.stream.toByteArray();
    }

    private void audioPages(List<byte[]> packets) {
        List<Lace> laces = new ArrayList<>();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        long samples = 0;
        for (byte[] packet : packets) {
            samples += OpusToc.samplesAt48kHz(packet);
            data.writeBytes(packet);
            List<Integer> values = lacingValues(packet.length);
            for (int i = 0; i < values.size(); i++) {
                boolean endsPacket = i == values.size() - 1;
                laces.add(new Lace(values.get(i), i == 0, endsPacket, samples));
            }
        }
        byte[] all = data.toByteArray();
        int next = 0;
        int offset = 0;
        while (next < laces.size()) {
            int end = Math.min(next + MAX_SEGMENTS_PER_PAGE, laces.size());
            List<Integer> lacing = new ArrayList<>();
            long granule = NO_PACKET_ENDS;
            int dataLength = 0;
            for (int i = next; i < end; i++) {
                Lace lace = laces.get(i);
                lacing.add(lace.length());
                dataLength += lace.length();
                if (lace.endsPacket()) {
                    granule = lace.granule();
                }
            }
            int flags = (laces.get(next).startsPacket() ? 0 : FLAG_CONTINUED)
                    | (end == laces.size() ? FLAG_END_OF_STREAM : 0);
            page(flags, granule, lacing, Arrays.copyOfRange(all, offset, offset + dataLength));
            offset += dataLength;
            next = end;
        }
    }

    private void page(int flags, long granule, List<byte[]> packets) {
        List<Integer> lacing = new ArrayList<>();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] packet : packets) {
            lacing.addAll(lacingValues(packet.length));
            body.writeBytes(packet);
        }
        page(flags, granule, lacing, body.toByteArray());
    }

    private void page(int flags, long granule, List<Integer> lacing, byte[] data) {
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES + lacing.size()).order(ByteOrder.LITTLE_ENDIAN);
        header.put("OggS".getBytes(StandardCharsets.US_ASCII));
        header.put((byte) 0);
        header.put((byte) flags);
        header.putLong(granule);
        header.putInt(SERIAL);
        header.putInt(sequence++);
        header.putInt(0);
        header.put((byte) lacing.size());
        for (int value : lacing) {
            header.put((byte) value);
        }
        byte[] page = ByteBuffer.allocate(header.capacity() + data.length)
                .put(header.array())
                .put(data)
                .array();
        ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN).putInt(22, crc(page));
        stream.writeBytes(page);
    }

    private static List<Integer> lacingValues(int length) {
        List<Integer> values = new ArrayList<>();
        int remaining = length;
        while (remaining >= 255) {
            values.add(255);
            remaining -= 255;
        }
        values.add(remaining);
        return values;
    }

    private static byte[] opusHead(int channels) {
        return ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
                .put("OpusHead".getBytes(StandardCharsets.US_ASCII))
                .put((byte) 1)
                .put((byte) channels)
                .putShort((short) 0)
                .putInt(INPUT_SAMPLE_RATE_HZ)
                .putShort((short) 0)
                .put((byte) 0)
                .array();
    }

    private static byte[] opusTags() {
        byte[] vendor = VENDOR.getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(8 + 4 + vendor.length + 4).order(ByteOrder.LITTLE_ENDIAN)
                .put("OpusTags".getBytes(StandardCharsets.US_ASCII))
                .putInt(vendor.length)
                .put(vendor)
                .putInt(0)
                .array();
    }

    private static int[] crcTable() {
        int[] table = new int[256];
        for (int index = 0; index < table.length; index++) {
            int register = index << 24;
            for (int bit = 0; bit < 8; bit++) {
                register = (register & 0x80000000) != 0 ? (register << 1) ^ 0x04C11DB7 : register << 1;
            }
            table[index] = register;
        }
        return table;
    }

    private static int crc(byte[] page) {
        int crc = 0;
        for (byte value : page) {
            crc = (crc << 8) ^ CRC_TABLE[(crc >>> 24) ^ (value & 0xFF)];
        }
        return crc;
    }

    private record Lace(int length, boolean startsPacket, boolean endsPacket, long granule) {
    }
}
