package dev.omatheusmesmo.qlawkus.agent;

/**
 * Who a piece of work belongs to. There is one owner today; recording the principal now keeps stored
 * boards readable when more than one exists.
 */
public final class Principals {

    /** The single owner of this agent. */
    public static final String OWNER = "owner";

    private Principals() {
    }
}
