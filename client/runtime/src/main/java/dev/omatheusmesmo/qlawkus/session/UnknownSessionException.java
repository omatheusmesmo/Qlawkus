package dev.omatheusmesmo.qlawkus.session;

/** A caller named a session that does not exist or is closed. */
public class UnknownSessionException extends IllegalArgumentException {

    public UnknownSessionException(String sessionId) {
        super("There is no open session " + sessionId);
    }
}
