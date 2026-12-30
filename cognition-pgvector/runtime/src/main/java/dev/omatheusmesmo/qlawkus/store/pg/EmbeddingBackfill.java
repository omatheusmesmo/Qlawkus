package dev.omatheusmesmo.qlawkus.store.pg;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * Rebuilds the vectors that {@code R__embedding_dimension} cleared when the embedding model changed
 * dimension, from the text every row keeps. Without it a model change, like NVIDIA retiring its 1024
 * model (#357), would leave every stored fact, journal and transcript unreachable by retrieval.
 *
 * <p>
 * It starts after boot on its own thread rather than inside startup: re-embedding a large store
 * takes as long as the provider does, and readiness should not wait for it. Retrieval keeps working
 * meanwhile, since a row without a vector simply never matches. It runs on the {@code batch}
 * workload, so a provider that throttles it cannot open the breaker the owner's next message uses.
 *
 * <p>
 * It is re-runnable by construction: it only ever selects rows that still lack a vector, so a run
 * cut short by a failure resumes where it stopped a few minutes later ({@link #reembedIfMissing}), as do the facts
 * saved while the model was down, and one cut short by a shutdown at the next boot.
 *
 * <p>
 * A provider can refuse one text for good (content screening) and reject the whole batch with it.
 * Such a batch is embedded one row at a time, the refused rows are left out for the rest of the run and
 * the others go on. A fixed text is tried first: when that is rejected too, the model is the problem and
 * the run stops instead of asking once per stored row.
 */
@ApplicationScoped
public class EmbeddingBackfill {

    static final String JOB = "embedding-backfill";
    private static final int BATCH = 32;
    private static final int NAMED_REFUSALS = 10;
    private static final String PROBE = "Qlawkus embedding check";

    private final Instance<DataSource> dataSources;
    private final EmbeddingModel embeddingModel;
    private final AgentMeters meters;
    private final CognitionBackendState backend;

    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean missing = new AtomicBoolean();
    private volatile long refusedCount;
    private volatile String lastFailure;

    @Inject
    public EmbeddingBackfill(Instance<DataSource> dataSources, EmbeddingModel embeddingModel, AgentMeters meters,
            CognitionBackendState backend) {
        this.dataSources = dataSources;
        this.embeddingModel = embeddingModel;
        this.meters = meters;
        this.backend = backend;
    }

    boolean isRunning() {
        return running.get();
    }

    /** A row was written without a vector, so the next {@link #reembedIfMissing} has work to do. */
    void somethingIsMissing() {
        missing.set(true);
    }

    /**
     * {@link #reembedMissing} when a row is known to lack its vector: one just written, or what a run that stopped left.
     * Rows whose text the provider refuses do not count, they wait for the next boot.
     */
    long reembedIfMissing() {
        return missing.get() && !running.get() ? reembedMissing() : 0;
    }

    /**
     * Computes the vectors of rows just written without one. What the model does not answer now is left to
     * {@link #reembedIfMissing}, so a caller that kept its rows has nothing to undo.
     */
    public void embedWritten() {
        somethingIsMissing();
        try {
            reembedIfMissing();
        } catch (RuntimeException e) {
            Log.warn(stoppedMessage(e));
        }
    }

    long refusedCount() {
        return refusedCount;
    }

    String lastFailure() {
        return lastFailure;
    }

    void onStart(@Observes StartupEvent event) {
        if (!backend.usesPostgres()) {
            return;
        }
        Thread.ofVirtual().name(JOB).start(() -> {
            try {
                WorkloadContext.runAs(WorkloadContext.BATCH, () -> meters.timeJob(JOB, this::reembedMissing));
            } catch (RuntimeException e) {
                Log.warn(stoppedMessage(e), e);
            }
        });
    }

    static String stoppedMessage(RuntimeException failure) {
        return "Re-embedding stored vectors stopped: " + Problems.describe(failure)
                + ". The rest is tried again every few minutes; check the embedding model and the database.";
    }

    static String refusedMessage(List<UUID> refused) {
        String ids = refused.stream().limit(NAMED_REFUSALS).map(UUID::toString).collect(Collectors.joining(", "));
        String more = refused.size() > NAMED_REFUSALS ? " and " + (refused.size() - NAMED_REFUSALS) + " more" : "";
        return "The embedding provider rejected the input of " + refused.size() + " stored rows, which stay without a vector"
                + " and are tried again at the next boot. Row ids: " + ids + more + ".";
    }

    /** Re-embeds every row without a vector that the provider accepts; returns how many it rebuilt. */
    public long reembedMissing() {
        running.set(true);
        missing.set(false);
        long rebuilt = 0;
        List<UUID> refused = new ArrayList<>();
        AtomicReference<String> failure = new AtomicReference<>();
        try {
            for (List<Row> rows = missing(refused); !rows.isEmpty(); rows = missing(refused)) {
                try {
                    rebuilt += embed(rows);
                } catch (InvalidRequestException rejected) {
                    try {
                        requireAcceptingModel(rejected);
                    } catch (RuntimeException abort) {
                        failure.set(Problems.describe(abort));
                        throw abort;
                    }
                    rebuilt += embedOneByOne(rows, refused, failure);
                }
            }
            if (rebuilt > 0) {
                Log.infof("Re-embedded %d stored vectors for the current embedding model", rebuilt);
            }
            if (!refused.isEmpty()) {
                Log.warn(refusedMessage(refused));
            }
            return rebuilt;
        } catch (RuntimeException e) {
            missing.set(true);
            if (failure.get() == null) {
                failure.set(Problems.describe(e));
            }
            throw e;
        } finally {
            refusedCount = refused.size();
            lastFailure = failure.get();
            running.set(false);
        }
    }

    private int embed(List<Row> rows) {
        write(rows, embeddingModel.embedAll(rows.stream().map(row -> TextSegment.from(row.text())).toList()).content());
        return rows.size();
    }

    private void requireAcceptingModel(InvalidRequestException rejected) {
        try {
            embeddingModel.embedAll(List.of(TextSegment.from(PROBE)));
        } catch (InvalidRequestException probeRejected) {
            throw rejected;
        }
    }

    private long embedOneByOne(List<Row> rows, List<UUID> refused, AtomicReference<String> failure) {
        long rebuilt = 0;
        for (Row row : rows) {
            try {
                rebuilt += embed(List.of(row));
            } catch (InvalidRequestException rejected) {
                refused.add(row.id());
                failure.set(Problems.describe(rejected));
            }
        }
        return rebuilt;
    }

    private List<Row> missing(List<UUID> refused) {
        try (Connection connection = dataSources.get().getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT embedding_id, text FROM embeddings WHERE embedding IS NULL AND embedding_id <> ALL (?) LIMIT "
                                + BATCH)) {
            statement.setArray(1, connection.createArrayOf("uuid", refused.toArray()));
            try (ResultSet result = statement.executeQuery()) {
                List<Row> rows = new ArrayList<>();
                while (result.next()) {
                    rows.add(new Row(result.getObject(1, UUID.class), result.getString(2)));
                }
                return rows;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read the vectors left to re-embed", e);
        }
    }

    private void write(List<Row> rows, List<Embedding> vectors) {
        try (Connection connection = dataSources.get().getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "UPDATE embeddings SET embedding = ?::vector WHERE embedding_id = ?")) {
            for (int i = 0; i < rows.size(); i++) {
                statement.setString(1, literal(vectors.get(i).vector()));
                statement.setObject(2, rows.get(i).id());
                statement.addBatch();
            }
            statement.executeBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not store re-embedded vectors", e);
        }
    }

    private static String literal(float[] vector) {
        List<String> parts = new ArrayList<>(vector.length);
        for (float component : vector) {
            parts.add(Float.toString(component));
        }
        return parts.stream().collect(Collectors.joining(",", "[", "]"));
    }

    private record Row(UUID id, String text) {
    }
}
