package dev.omatheusmesmo.qlawkus.messaging.progress;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import io.quarkiverse.langchain4j.compaction.CompactionReport;

/** Edits the in-chat tool progress line while a session compacts. */
@ApplicationScoped
class CompactionProgressNotice {

    private final ToolProgressRouter router;

    @Inject
    CompactionProgressNotice(ToolProgressRouter router) {
        this.router = router;
    }

    void onCompaction(@Observes CompactionReport report) {
        if (report == null || report.memoryId() == null) {
            return;
        }
        router.compactionInProgress(String.valueOf(report.memoryId()));
    }
}
