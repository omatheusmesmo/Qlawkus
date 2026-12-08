package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

@ApplicationScoped
public class CrewDiagnostics implements DiagnosticsContributor {

    private final SpecialistCatalog catalog;
    private final CrewService crews;

    @Inject
    CrewDiagnostics(SpecialistCatalog catalog, CrewService crews) {
        this.catalog = catalog;
        this.crews = crews;
    }

    @Override
    public List<DiagnosticLine> lines() {
        long active = crews.list().stream().filter(crew -> !crew.settled()).count();
        return List.of(line(catalog.list().size(), active));
    }

    static DiagnosticLine line(int specialists, long active) {
        return new DiagnosticLine("crews", "specialists=%d active=%d".formatted(specialists, active),
                DiagnosticLine.Severity.OK, null);
    }
}
