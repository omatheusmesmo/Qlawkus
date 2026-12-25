package dev.omatheusmesmo.qlawkus.messaging.tts;

/**
 * Reads the table of contents of a raw Opus packet (RFC 6716, section 3.1). The number of 48 kHz samples a
 * packet decodes to comes from its configuration and its frame count, so the granule positions of an Ogg
 * Opus stream can only be computed from it. A packet the decoder would refuse is rejected here.
 */
final class OpusToc {

    private static final int MAX_SAMPLES_PER_PACKET = 5760;
    private static final int[] SILK_FRAME_SAMPLES = { 480, 960, 1920, 2880 };
    private static final int[] HYBRID_FRAME_SAMPLES = { 480, 960 };
    private static final int[] CELT_FRAME_SAMPLES = { 120, 240, 480, 960 };

    private OpusToc() {
    }

    static int samplesAt48kHz(byte[] packet) {
        requireNonEmpty(packet);
        int toc = packet[0] & 0xFF;
        int frames = switch (toc & 0x03) {
            case 0 -> 1;
            case 1, 2 -> 2;
            default -> multiFrameCount(packet);
        };
        int samples = frames * frameSamples(toc >> 3);
        if (samples > MAX_SAMPLES_PER_PACKET) {
            throw malformed("it carries " + samples + " samples, more than 120 ms");
        }
        return samples;
    }

    static int channels(byte[] packet) {
        requireNonEmpty(packet);
        return (packet[0] & 0x04) != 0 ? 2 : 1;
    }

    private static int multiFrameCount(byte[] packet) {
        if (packet.length < 2) {
            throw malformed("a multi-frame packet has no frame count");
        }
        int frames = packet[1] & 0x3F;
        if (frames == 0) {
            throw malformed("a multi-frame packet declares no frames");
        }
        return frames;
    }

    private static int frameSamples(int config) {
        if (config < 12) {
            return SILK_FRAME_SAMPLES[config % 4];
        }
        if (config < 16) {
            return HYBRID_FRAME_SAMPLES[config % 2];
        }
        return CELT_FRAME_SAMPLES[config % 4];
    }

    private static void requireNonEmpty(byte[] packet) {
        if (packet == null || packet.length == 0) {
            throw malformed("it is empty");
        }
    }

    private static IllegalStateException malformed(String reason) {
        return new IllegalStateException("An Opus packet is malformed: " + reason);
    }
}
