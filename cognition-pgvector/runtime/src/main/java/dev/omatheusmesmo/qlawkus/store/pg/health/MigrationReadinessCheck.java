package dev.omatheusmesmo.qlawkus.store.pg.health;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;

import dev.omatheusmesmo.qlawkus.store.pg.CognitionBackendState;

/**
 * Reports whether the schema is at the version this build expects.
 *
 * <p>
 * The built-in datasource check answers "is Postgres reachable", which is a different question: a
 * pod pointed at a database that is behind on migrations connects successfully, passes readiness, and
 * then fails at query time - the worst place to discover it.
 *
 * <p>
 * This check lives in {@code qlawkus-cognition-pgvector} rather than in {@code qlawkus-client}
 * because it is meaningless anywhere else. A markdown-only build has no datasource and no migrations,
 * so the check must be absent there rather than conditional - the same module-level reasoning that
 * keeps the whole Postgres backend out of {@code client}.
 *
 * <p>
 * Under the shipped defaults ({@code quarkus.flyway.migrate-at-start=true}) this reports UP on
 * every poll, because the agent applies its own migrations before it serves anything. It earns its
 * place in the deployments that turn that off: where the application has no DDL rights and a DBA
 * applies migrations out of band, or where a rolling deploy puts a pod carrying a newer migration set
 * in front of a database that has not been upgraded yet. In both cases the pod should stay out of the
 * load balancer until the schema catches up, and flip to ready on its own once it does - which is why
 * this re-queries while migrations are pending, and once the schema is current it stops asking Flyway.
 * Each Flyway call logs its {@code Database:} line at INFO, so polling a settled schema every few
 * seconds would bury the log; a settled schema cannot become pending without a new deployment.
 *
 * <p>
 * On a markdown boot the datasource and Flyway are switched off, so there is no schema to be behind and
 * the check reports UP without asking Flyway, whose inactive bean would otherwise throw.
 */
@Readiness
public class MigrationReadinessCheck implements HealthCheck {

    static final String NAME = "qlawkus-migrations";

    private final Instance<Flyway> flyway;
    private final CognitionBackendState backend;

    private volatile boolean settled;

    @Inject
    public MigrationReadinessCheck(Instance<Flyway> flyway, CognitionBackendState backend) {
        this.flyway = flyway;
        this.backend = backend;
    }

    @Override
    public HealthCheckResponse call() {
        if (!backend.usesPostgres()) {
            return HealthCheckResponse.named(NAME).up().withData("backend", "markdown").build();
        }
        if (!flyway.isResolvable()) {
            return HealthCheckResponse.named(NAME).up().withData("flyway", "unavailable").build();
        }
        if (settled) {
            return HealthCheckResponse.named(NAME).up().withData("pending", 0).build();
        }
        try {
            MigrationInfo[] pending = flyway.get().info().pending();
            if (pending.length > 0) {
                return HealthCheckResponse.named(NAME)
                        .down()
                        .withData("pending", pending.length)
                        .withData("nextVersion", describe(pending[0]))
                        .build();
            }
            settled = true;
            return HealthCheckResponse.named(NAME).up().withData("pending", 0).build();
        } catch (RuntimeException e) {
            return HealthCheckResponse.named(NAME)
                    .down()
                    .withData("error", e.getClass().getSimpleName())
                    .build();
        }
    }

    private static String describe(MigrationInfo info) {
        return info.getVersion() == null ? info.getDescription() : info.getVersion().toString();
    }
}
