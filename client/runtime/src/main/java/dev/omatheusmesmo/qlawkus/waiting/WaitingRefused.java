package dev.omatheusmesmo.qlawkus.waiting;

/** A dismiss that the list refuses, with the HTTP status the admin endpoint answers. */
public final class WaitingRefused extends RuntimeException {

    private final int status;

    public WaitingRefused(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
