package dev.omatheusmesmo.qlawkus.messaging;

/** What a turn of the agent answered, which turn it was when it can be marked, and whether the owner is to hear it. */
record AgentResult(String text, String turnId, boolean voiceRequested, String language) {

    static AgentResult textOnly(String text) {
        return new AgentResult(text, null, false, null);
    }
}
