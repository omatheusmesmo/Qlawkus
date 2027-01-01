package dev.omatheusmesmo.qlawkus.dto;

import dev.omatheusmesmo.qlawkus.permission.SessionPair;

/**
 * The API view of one session pair allowed to message in both directions.
 */
public record SessionPairView(String first, String second) {

    public static SessionPairView of(SessionPair pair) {
        return new SessionPairView(pair.first(), pair.second());
    }
}
