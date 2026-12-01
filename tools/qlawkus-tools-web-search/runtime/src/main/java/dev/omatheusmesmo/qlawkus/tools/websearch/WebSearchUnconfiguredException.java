package dev.omatheusmesmo.qlawkus.tools.websearch;

/** The default engine has no SearXNG endpoint, so no request was sent. It never counts as a backend failure. */
public final class WebSearchUnconfiguredException extends IllegalStateException {

    public WebSearchUnconfiguredException() {
        super("qlawkus.web-search.base-url is not configured");
    }
}
