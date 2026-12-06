package dev.omatheusmesmo.qlawkus.messaging.tts;

/**
 * Identifies the container of synthesized audio from its first bytes, so a provider that answers with
 * something other than MP3 is named and typed correctly by the platform that receives it. Audio that
 * matches nothing is treated as MP3, which is what every provider returned before.
 */
public final class VoiceAudio {

    private VoiceAudio() {
    }

    public static String extension(byte[] audio) {
        return detect(audio).extension;
    }

    public static String mediaType(byte[] audio) {
        return detect(audio).mediaType;
    }

    private static Format detect(byte[] audio) {
        if (audio == null || audio.length < 12) {
            return Format.MP3;
        }
        if (startsWith(audio, 0, "RIFF") && startsWith(audio, 8, "WAVE")) {
            return Format.WAV;
        }
        if (startsWith(audio, 0, "OggS")) {
            return Format.OGG;
        }
        if (startsWith(audio, 0, "fLaC")) {
            return Format.FLAC;
        }
        if (startsWith(audio, 4, "ftyp")) {
            return Format.M4A;
        }
        return Format.MP3;
    }

    private static boolean startsWith(byte[] audio, int offset, String magic) {
        for (int i = 0; i < magic.length(); i++) {
            if (audio[offset + i] != (byte) magic.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private enum Format {
        MP3("mp3", "audio/mpeg"),
        WAV("wav", "audio/wav"),
        OGG("ogg", "audio/ogg"),
        FLAC("flac", "audio/flac"),
        M4A("m4a", "audio/mp4");

        private final String extension;
        private final String mediaType;

        Format(String extension, String mediaType) {
            this.extension = extension;
            this.mediaType = mediaType;
        }
    }
}
