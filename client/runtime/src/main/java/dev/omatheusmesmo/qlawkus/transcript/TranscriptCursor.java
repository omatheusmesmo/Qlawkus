package dev.omatheusmesmo.qlawkus.transcript;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import dev.omatheusmesmo.qlawkus.store.TranscriptScan;

/** The place where a page ended, as one word that fits in an address. */
final class TranscriptCursor {

    private static final char SEPARATOR = '\n';

    private TranscriptCursor() {
    }

    static String write(TranscriptScan.Position position) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((position.at() + SEPARATOR + position.key()).getBytes(StandardCharsets.UTF_8));
    }

    static TranscriptScan.Position read(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String text = new String(Base64.getUrlDecoder().decode(cursor.strip()), StandardCharsets.UTF_8);
            int end = text.indexOf(SEPARATOR);
            if (end >= 0 && text.indexOf('\0') < 0) {
                return new TranscriptScan.Position(text.substring(0, end), text.substring(end + 1));
            }
        } catch (IllegalArgumentException notBase64) {
            throw new IllegalArgumentException("cursor must be the nextCursor of an earlier answer", notBase64);
        }
        throw new IllegalArgumentException("cursor must be the nextCursor of an earlier answer");
    }
}
