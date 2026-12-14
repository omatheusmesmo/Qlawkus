package dev.omatheusmesmo.qlawkus.messaging.tts;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits the body of a Riva {@code opus} answer, a sequence of records that each hold a 4-byte little-endian
 * length and one raw Opus packet, into its packets. The body must end exactly at a record boundary and every
 * packet must have a valid table of contents, otherwise the answer is neither Opus nor Ogg and is refused.
 */
final class LengthPrefixedOpus {

    private static final int LENGTH_BYTES = 4;

    private LengthPrefixedOpus() {
    }

    static List<byte[]> parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw malformed("the answer is empty");
        }
        ByteBuffer buffer = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        List<byte[]> packets = new ArrayList<>();
        while (buffer.hasRemaining()) {
            if (buffer.remaining() < LENGTH_BYTES) {
                throw malformed("trailing bytes do not form a record length");
            }
            long length = Integer.toUnsignedLong(buffer.getInt());
            if (length == 0 || length > buffer.remaining()) {
                throw malformed("a record length of " + length + " does not fit the answer");
            }
            byte[] packet = new byte[(int) length];
            buffer.get(packet);
            OpusToc.samplesAt48kHz(packet);
            packets.add(packet);
        }
        return packets;
    }

    private static IllegalStateException malformed(String reason) {
        return new IllegalStateException(
                "The riva TTS answer is neither Ogg nor length-prefixed Opus packets: " + reason);
    }
}
