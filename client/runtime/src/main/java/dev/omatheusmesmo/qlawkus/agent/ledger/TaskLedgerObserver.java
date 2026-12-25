package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.util.List;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.observability.api.event.ToolExecutedEvent;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuard;

/**
 * Feeds the task ledger from langchain4j's tool event, which both the synchronous and the streamed tool loop fire
 * for every tool a turn runs (the tools declared on the AI service as well as the {@code @QlawTool} ones), with the
 * conversation id in its invocation context.
 */
@ApplicationScoped
public class TaskLedgerObserver {

    private final TaskLedgers ledgers;

    @Inject
    public TaskLedgerObserver(TaskLedgers ledgers) {
        this.ledgers = ledgers;
    }

    void onToolExecuted(@Observes ToolExecutedEvent event) {
        if (!ledgers.trackingEnabled() || event.invocationContext() == null) {
            return;
        }
        ledgers.record(event.invocationContext().chatMemoryId(), event.request(), text(event.resultContents()),
                failed(event), RereadGuard.textHash(event.invocationContext(), event.request()));
    }

    private static String text(List<Content> contents) {
        return contents == null ? ""
                : contents.stream().filter(TextContent.class::isInstance)
                        .map(content -> ((TextContent) content).text()).collect(Collectors.joining("\n"));
    }

    private static boolean failed(ToolExecutedEvent event) {
        try {
            return event.isError();
        } catch (UnsupportedOperationException notReported) {
            return false;
        }
    }
}
