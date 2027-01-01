package dev.omatheusmesmo.qlawkus.triggers;

/** How a trigger checks the caller: a bearer token, or a GitHub-style HMAC of the raw body. */
public enum TriggerAuthMode {
    BEARER,
    HMAC
}
