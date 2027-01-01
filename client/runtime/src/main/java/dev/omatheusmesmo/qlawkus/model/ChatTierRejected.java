package dev.omatheusmesmo.qlawkus.model;

import jakarta.ws.rs.core.Response;

/** A chat request named a tier that this instance will not use. */
public final class ChatTierRejected extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final Response.Status status;

    public ChatTierRejected(Response.Status status, String message) {
        super(message);
        this.status = status;
    }

    public Response.Status status() {
        return status;
    }
}
