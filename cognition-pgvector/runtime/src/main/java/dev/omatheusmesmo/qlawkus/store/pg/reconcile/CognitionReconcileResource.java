package dev.omatheusmesmo.qlawkus.store.pg.reconcile;

import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.store.pg.CognitionBackendState;
import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler.Direction;
import io.quarkus.security.Authenticated;

/**
 * Admin endpoints for reconciling/migrating cognition data between the markdown files and pgvector.
 * Only present when the qlawkus-cognition-pgvector extension is on the classpath.
 */
@Path("/api/admin/cognition")
@Authenticated
public class CognitionReconcileResource {

    private final CognitionReconciler reconciler;
    private final CognitionMigrator migrator;
    private final CognitionBackendState backend;

    @Inject
    public CognitionReconcileResource(CognitionReconciler reconciler, CognitionMigrator migrator,
            CognitionBackendState backend) {
        this.reconciler = reconciler;
        this.migrator = migrator;
        this.backend = backend;
    }

    /** Bidirectional, non-destructive union of files and pgvector. Idempotent. */
    @POST
    @Path("/reconcile")
    public Response reconcile() {
        if (!backend.usesPostgres()) {
            return noDatabase();
        }
        return Response.ok(reconciler.reconcileAll()).build();
    }

    /**
     * One-directional copy, overwriting destination singletons.
     * {@code direction=files-to-pg} or {@code direction=pg-to-files}.
     */
    @POST
    @Path("/migrate")
    public Response migrate(@QueryParam("direction") String direction) {
        if (!backend.usesPostgres()) {
            return noDatabase();
        }
        Direction parsed = parse(direction);
        if (parsed == null) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "direction must be 'files-to-pg' or 'pg-to-files'"))
                    .build();
        }
        return Response.ok(migrator.migrate(parsed)).build();
    }

    private static Response noDatabase() {
        return Response.status(Response.Status.CONFLICT)
                .entity(Map.of("error",
                        "this boot runs on markdown; set qlawkus.cognition.backend to hybrid or pgvector and configure a datasource"))
                .build();
    }

    private static Direction parse(String direction) {
        if (direction == null) {
            return null;
        }
        return switch (direction.toLowerCase().replace('_', '-')) {
            case "files-to-pg" -> Direction.FILES_TO_PG;
            case "pg-to-files" -> Direction.PG_TO_FILES;
            default -> null;
        };
    }
}
