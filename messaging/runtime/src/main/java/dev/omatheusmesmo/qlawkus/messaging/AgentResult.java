package dev.omatheusmesmo.qlawkus.messaging;

/** What a turn of the agent answered, and whether the owner is to hear it. */
record AgentResult(String text, boolean voiceRequested, String language) {

    static AgentResult textOnly(String text) {
        return new AgentResult(text, false, null);
    }
}
