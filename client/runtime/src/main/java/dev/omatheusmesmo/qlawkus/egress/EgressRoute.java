package dev.omatheusmesmo.qlawkus.egress;

import java.util.Locale;

/** The clients a request can leave the agent through. */
public enum EgressRoute {

    /** Model providers, messaging platforms, Google, web search and every other REST client. */
    REST_CLIENT,
    /** Pages the model reads, one entry for each redirect followed. */
    WEB_FETCH,
    /** MCP servers reached over HTTP. */
    MCP;

    /** As it is written in the report and in the meter. */
    public String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
