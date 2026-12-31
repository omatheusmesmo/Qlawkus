package dev.omatheusmesmo.qlawkus.console.management;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.console.ConsoleConfig;
import dev.omatheusmesmo.qlawkus.dto.SessionListItem;
import dev.omatheusmesmo.qlawkus.ops.ToolCatalog;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.tool.ToolSucceeded;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * The first tasks the console suggests to a new owner. One shows only while a tool that can carry it out is there, and is
 * ticked by the first successful call of such a tool, wherever it was asked for. The list goes away for good once the owner
 * dismisses it or everything on it is done, and never appears on an agent that was already in use.
 */
@ApplicationScoped
public class FirstTasks {

    private static final String DIRECTORY = "console";
    private static final String FILE_NAME = "first-tasks.json";

    private final List<FirstTaskCatalog.Entry> catalog;
    private final FirstTaskFile file;
    private final Supplier<Set<String>> tools;
    private final BooleanSupplier used;
    private FirstTaskFile.State state;

    @Inject
    FirstTasks(AgentConfig agent, ConsoleConfig console, ToolCatalog offered, ToolAccessRegistry access,
            OwnerSessions sessions) {
        this(FirstTaskCatalog.load(console.firstTasks().file().map(Path::of)),
                Path.of(agent.state().root(), DIRECTORY, FILE_NAME), () -> usable(offered, access), () -> inUse(sessions));
    }

    FirstTasks(List<FirstTaskCatalog.Entry> catalog, Path file, Supplier<Set<String>> tools, BooleanSupplier used) {
        this.catalog = catalog;
        this.file = new FirstTaskFile(file);
        this.tools = tools;
        this.used = used;
    }

    /**
     * Decides once whether this agent is new. It has to be now: the message of the owner is stored before the first tool
     * runs, so a later look would take every new agent for one in use.
     */
    void onStart(@Observes @Priority(Interceptor.Priority.LIBRARY_AFTER) StartupEvent start) {
        begin();
    }

    synchronized void begin() {
        if (catalog.isEmpty()) {
            return;
        }
        state = file.read().orElse(null);
        if (state != null) {
            return;
        }
        try {
            save(used.getAsBoolean() ? FirstTaskFile.State.FRESH.closedAs(FirstTaskFile.Closed.EXISTING)
                    : FirstTaskFile.State.FRESH);
        } catch (RuntimeException e) {
            Log.warnf("Cannot tell whether this agent is new (%s), so the first tasks are not shown",
                    e.getClass().getSimpleName());
        }
    }

    void onSuccess(@Observes ToolSucceeded call) {
        succeeded(call.tool());
    }

    synchronized void succeeded(String tool) {
        if (!isOpen()) {
            return;
        }
        List<String> ticked = catalog.stream().filter(entry -> entry.tools().contains(tool))
                .map(FirstTaskCatalog.Entry::id).filter(id -> !state.done().contains(id)).toList();
        if (ticked.isEmpty()) {
            return;
        }
        save(state.with(ticked));
    }

    /**
     * The tasks to show, or none when the list is closed. It closes here once all of them are done, and not when a tool
     * succeeds: a guest or a worker of a crew is offered fewer tools, so their turn would take a part for the whole.
     */
    public synchronized List<FirstTaskView> open() {
        if (!isOpen()) {
            return List.of();
        }
        Set<String> usable = tools.get();
        List<FirstTaskView> shown = catalog.stream().filter(entry -> entry.tools().stream().anyMatch(usable::contains))
                .map(entry -> new FirstTaskView(entry.id(), entry.title(), entry.prompt(), state.done().contains(entry.id())))
                .toList();
        if (!shown.isEmpty() && shown.stream().allMatch(FirstTaskView::done)) {
            save(state.closedAs(FirstTaskFile.Closed.COMPLETED));
            return List.of();
        }
        return shown;
    }

    public Optional<String> promptOf(String id) {
        return open().stream().filter(task -> task.id().equals(id)).map(FirstTaskView::prompt).findFirst();
    }

    public synchronized void dismiss() {
        if (isOpen()) {
            save(state.closedAs(FirstTaskFile.Closed.DISMISSED));
        }
    }

    private boolean isOpen() {
        return state != null && state.closed() == null;
    }

    /** The memory keeps the state also when the disk refuses it: the list then comes back after a restart, at worst. */
    private void save(FirstTaskFile.State next) {
        state = next;
        try {
            file.write(next);
        } catch (UncheckedIOException e) {
            Log.warn("The first tasks cannot be saved, so they come back after a restart", e);
        }
    }

    /** What the next turn offers. A tool an AI service declares is not in the catalog, but it is there on every turn. */
    private static Set<String> usable(ToolCatalog offered, ToolAccessRegistry access) {
        Set<String> names = new TreeSet<>(offered.toolNames());
        names.addAll(access.declaredByServices());
        return names;
    }

    private static boolean inUse(OwnerSessions sessions) {
        return sessions.list().stream().anyMatch(session -> session.status() == SessionStatus.CLOSED
                || hasMessages(sessions, session));
    }

    private static boolean hasMessages(OwnerSessions sessions, SessionListItem session) {
        return !sessions.messages(session.id(), null, 1).messages().isEmpty();
    }
}
