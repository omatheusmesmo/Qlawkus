package dev.omatheusmesmo.qlawkus.agent;

/** The messages that wait for the quiet hours to end or for a place in the limit of their chat. */
public interface HeldMessages {

    HeldMessagesStatus status();

    /** Throws away everything that waits, and says how many messages that were. */
    int discard();
}
