package dev.omatheusmesmo.qlawkus.session;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import io.quarkiverse.langchain4j.compaction.CompactionReport;

@ApplicationScoped
class SessionCompactionObserver {

    private final SessionCompactionTracker tracker;

    @Inject
    SessionCompactionObserver(SessionCompactionTracker tracker) {
        this.tracker = tracker;
    }

    void onCompaction(@Observes CompactionReport report) {
        tracker.onCompaction(report);
    }
}
