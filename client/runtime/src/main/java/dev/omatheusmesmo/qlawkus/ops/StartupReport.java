package dev.omatheusmesmo.qlawkus.ops;

import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.DEGRADED;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;

import io.quarkus.arc.ClientProxy;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

@ApplicationScoped
public class StartupReport {

    private final Instance<DiagnosticsContributor> contributors;
    private final StartupWork startupWork;

    @Inject
    public StartupReport(Instance<DiagnosticsContributor> contributors, StartupWork startupWork) {
        this.contributors = contributors;
        this.startupWork = startupWork;
    }

    public void onStart(@Observes @Priority(Interceptor.Priority.LIBRARY_AFTER + 1000) StartupEvent event) {
        startupWork.startAfterOthers("startup-report", this::write);
    }

    private void write() {
        try {
            List<DiagnosticLine> lines = collect();
            if (startupWork.stopping()) {
                return;
            }
            Log.info(block(lines));
            lines.stream().filter(line -> line.severity() == DEGRADED).map(StartupReport::warning)
                    .forEach(warning -> Log.warn(warning));
            for (DiagnosticsContributor contributor : contributors) {
                contributor.warnings().forEach(warning -> Log.warn(warning));
            }
        } catch (RuntimeException e) {
            Log.warnf("Startup report not written: %s", e.getClass().getSimpleName());
        }
    }

    public List<DiagnosticLine> collect() {
        List<DiagnosticLine> lines = new ArrayList<>();
        for (DiagnosticsContributor contributor : contributors) {
            lines.addAll(linesOf(contributor));
        }
        lines.sort(Comparator.comparing(DiagnosticLine::subsystem));
        return List.copyOf(lines);
    }

    public static String block(List<DiagnosticLine> lines) {
        return Stream.concat(Stream.of("Qlawkus ready"),
                lines.stream().map(line -> "  %-16s %s".formatted(line.subsystem(), line.summary())))
                .collect(Collectors.joining("\n"));
    }

    public static String warning(DiagnosticLine line) {
        return line.action() == null
                ? "%s: %s".formatted(line.subsystem(), line.summary())
                : "%s: %s. %s".formatted(line.subsystem(), line.summary(), line.action());
    }

    private static List<DiagnosticLine> linesOf(DiagnosticsContributor contributor) {
        try {
            return List.copyOf(contributor.lines());
        } catch (RuntimeException e) {
            String name = ClientProxy.unwrap(contributor).getClass().getSimpleName();
            return List.of(new DiagnosticLine(name, "unknown (%s)".formatted(e.getClass().getSimpleName()), DEGRADED,
                    null));
        }
    }
}
