package dev.omatheusmesmo.qlawkus.model;

/**
 * A model call whose caller stopped waiting: its own deadline ended, or the application is stopping. It says
 * nothing about the provider and nobody is left to read an answer, so it is neither retried nor sent to the
 * next tier.
 */
public final class AbandonedCallException extends RuntimeException {

    AbandonedCallException(Throwable cause) {
        super("The caller stopped waiting for the model", cause);
    }
}
