package dev.omatheusmesmo.qlawkus.messaging.tts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class VoiceAudioTest {

    @Test
    void namesWavAudio() {
        byte[] wav = audio("RIFF\0\0\0\0WAVE");

        assertEquals("wav", VoiceAudio.extension(wav));
        assertEquals("audio/wav", VoiceAudio.mediaType(wav));
    }

    @Test
    void namesOggAudio() {
        byte[] ogg = audio("OggS\0\2\0\0\0\0\0\0");

        assertEquals("ogg", VoiceAudio.extension(ogg));
        assertEquals("audio/ogg", VoiceAudio.mediaType(ogg));
    }

    @Test
    void namesFlacAudio() {
        byte[] flac = audio("fLaC\0\0\0\0\0\0\0\0");

        assertEquals("flac", VoiceAudio.extension(flac));
        assertEquals("audio/flac", VoiceAudio.mediaType(flac));
    }

    @Test
    void namesMp4Audio() {
        byte[] m4a = audio("\0\0\0\0ftypM4A ");

        assertEquals("m4a", VoiceAudio.extension(m4a));
        assertEquals("audio/mp4", VoiceAudio.mediaType(m4a));
    }

    @Test
    void treatsMp3AndAnythingUnrecognizedAsMp3() {
        byte[] mp3 = audio("ID3\4\0\0\0\0\0\0\0\0");
        byte[] unknown = audio("not audio at all");

        assertEquals("mp3", VoiceAudio.extension(mp3));
        assertEquals("audio/mpeg", VoiceAudio.mediaType(mp3));
        assertEquals("mp3", VoiceAudio.extension(unknown));
        assertEquals("audio/mpeg", VoiceAudio.mediaType(unknown));
    }

    @Test
    void treatsShortAndMissingAudioAsMp3() {
        assertEquals("mp3", VoiceAudio.extension(new byte[] { 0x52, 0x49 }));
        assertEquals("audio/mpeg", VoiceAudio.mediaType(null));
    }

    private static byte[] audio(String firstBytes) {
        byte[] source = firstBytes.getBytes(StandardCharsets.US_ASCII);
        byte[] padded = new byte[Math.max(source.length, 12)];
        System.arraycopy(source, 0, padded, 0, source.length);
        return padded;
    }
}
