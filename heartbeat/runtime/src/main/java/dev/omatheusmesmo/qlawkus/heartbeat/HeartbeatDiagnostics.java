package dev.omatheusmesmo.qlawkus.heartbeat;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

@ApplicationScoped
public class HeartbeatDiagnostics implements DiagnosticsContributor {

    private final HeartbeatService service;

    @Inject
    HeartbeatDiagnostics(HeartbeatService service) {
        this.service = service;
    }

    @Override
    public List<DiagnosticLine> lines() {
        return List.of(line(service.status().settings()));
    }

    static DiagnosticLine line(HeartbeatSettings settings) {
        return new DiagnosticLine("heartbeat", "enabled=%s every=%dm".formatted(settings.enabled(),
                settings.intervalMinutes()), DiagnosticLine.Severity.OK, null);
    }
}
