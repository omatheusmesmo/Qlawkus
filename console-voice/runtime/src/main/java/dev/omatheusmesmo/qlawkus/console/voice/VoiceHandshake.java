package dev.omatheusmesmo.qlawkus.console.voice;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import io.quarkus.websockets.next.WebSocketConnection;

/** Reads handshake parameters for the live voice socket. */
final class VoiceHandshake {

    private VoiceHandshake() {
    }

    static String sessionId(WebSocketConnection connection) {
        String query = connection.handshakeRequest().query();
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String part : query.split("&")) {
            int equals = part.indexOf('=');
            if (equals > 0 && "sessionId".equals(part.substring(0, equals))) {
                return URLDecoder.decode(part.substring(equals + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
