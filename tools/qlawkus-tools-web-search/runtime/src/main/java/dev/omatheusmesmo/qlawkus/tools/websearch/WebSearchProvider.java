package dev.omatheusmesmo.qlawkus.tools.websearch;

import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;

/**
 * Guards the search engine with a MicroProfile Fault Tolerance circuit breaker: after three failures in a row the
 * backend is not called for 30 seconds, and the calls in that time fail fast. A missing endpoint is skipped by the
 * breaker, so it never pauses a backend that was never reached.
 */
@ApplicationScoped
public class WebSearchProvider {

    static final int FAILURES_BEFORE_PAUSE = 3;
    static final int PAUSE_SECONDS = 30;

    private final WebSearchEngine engine;
    private final AtomicBoolean pauseAnnounced = new AtomicBoolean();

    @Inject
    public WebSearchProvider(WebSearchEngine engine) {
        this.engine = engine;
    }

    @CircuitBreaker(requestVolumeThreshold = FAILURES_BEFORE_PAUSE, failureRatio = 1.0, delay = PAUSE_SECONDS,
            delayUnit = ChronoUnit.SECONDS, successThreshold = 1, skipOn = WebSearchUnconfiguredException.class)
    public WebSearchResults search(WebSearchRequest request) {
        pauseAnnounced.set(false);
        return engine.search(request);
    }

    /** True for the first call that finds the breaker open since the backend last ran, so the pause is logged once. */
    public boolean announcePause() {
        return pauseAnnounced.compareAndSet(false, true);
    }
}
