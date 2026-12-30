package dev.omatheusmesmo.qlawkus.export;

/** What an import does with what the agent already has. */
enum ImportMode {

    /** It stays as it is, and only what is missing is added. */
    ADD,

    /** The archive wins, and what it does not hold is removed. */
    REPLACE
}
