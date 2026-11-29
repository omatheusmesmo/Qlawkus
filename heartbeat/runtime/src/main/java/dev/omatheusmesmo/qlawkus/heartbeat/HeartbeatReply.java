package dev.omatheusmesmo.qlawkus.heartbeat;

/**
 * What a heartbeat turn answered. {@value #TOKEN} at the start or end of a reply no longer than the
 * acknowledgement limit means there is nothing to tell the owner, and the reply is dropped. Anything else
 * is an alert, kept as the model wrote it apart from a token at either end.
 */
record HeartbeatReply(String alert) {

    static final String TOKEN = "HEARTBEAT_OK";

    boolean acknowledged() {
        return alert == null;
    }

    static HeartbeatReply parse(String text, int ackMaxChars) {
        if (text == null || text.isBlank()) {
            return new HeartbeatReply(null);
        }
        String reply = text.strip();
        String rest;
        if (reply.startsWith(TOKEN)) {
            rest = reply.substring(TOKEN.length()).strip();
        } else if (reply.endsWith(TOKEN)) {
            rest = reply.substring(0, reply.length() - TOKEN.length()).strip();
        } else {
            return new HeartbeatReply(reply);
        }
        return rest.length() <= ackMaxChars ? new HeartbeatReply(null) : new HeartbeatReply(rest);
    }
}
