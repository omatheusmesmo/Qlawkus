package dev.omatheusmesmo.qlawkus.heartbeat;

/** How a heartbeat turn treats the tools that change something, since nobody watches it. */
public enum HeartbeatUnattended {

    /** The owner's permission matrix decides, with the unattended floor: a delete or a send always waits. */
    MATRIX,

    /** Every tool that is not a read waits for the owner, whatever the matrix says. */
    READ_ONLY
}
