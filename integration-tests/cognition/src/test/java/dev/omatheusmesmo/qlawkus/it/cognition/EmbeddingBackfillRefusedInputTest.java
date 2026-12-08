package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingBackfill;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class EmbeddingBackfillRefusedInputTest {

    private static final String REFUSED = "refused by the provider";

    @InjectMock
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingBackfill backfill;

    @Inject
    DataSource dataSource;

    @Inject
    EmbeddingRepository embeddingRepository;

    @ConfigProperty(name = "quarkus.langchain4j.pgvector.dimension")
    int dimension;

    @AfterEach
    @Transactional
    void cleanup() {
        embeddingRepository.deleteAll();
    }

    @Test
    void moreRefusedRowsThanOneBatchDoNotKeepTheOthersWithoutAVector() throws SQLException {
        refuseTextsContaining(REFUSED);
        for (int i = 0; i < 33; i++) {
            insertWithoutVector(REFUSED + " " + i);
        }
        insertWithoutVector("the owner keeps bees on the roof");
        insertWithoutVector("the owner drinks green tea");

        assertEquals(2, backfill.reembedMissing());

        assertEquals(33, rowsWithoutVector());
        assertEquals(0, backfill.reembedMissing(), "a later run ends instead of looping on the refused rows");
    }

    @Test
    void aModelThatRefusesEverythingStopsTheRunInsteadOfAskingRowByRow() throws SQLException {
        refuseTextsContaining("");
        insertWithoutVector("the owner keeps bees on the roof");
        insertWithoutVector("the owner drinks green tea");

        assertThrows(InvalidRequestException.class, backfill::reembedMissing);

        verify(embeddingModel, times(2)).embedAll(anyList());
        assertEquals(2, rowsWithoutVector());
    }

    @Test
    void aTransientFailureStopsTheRunAtOnce() throws SQLException {
        when(embeddingModel.embedAll(anyList()))
                .thenThrow(new InternalServerException(new HttpException(503, "unavailable")));
        insertWithoutVector("the owner keeps bees on the roof");

        assertThrows(InternalServerException.class, backfill::reembedMissing);

        verify(embeddingModel, times(1)).embedAll(anyList());
    }

    private void refuseTextsContaining(String marker) {
        when(embeddingModel.embedAll(anyList())).thenAnswer(call -> {
            List<TextSegment> segments = call.getArgument(0);
            if (segments.stream().anyMatch(segment -> segment.text().contains(marker))) {
                throw new InvalidRequestException(new HttpException(422, "input rejected by content safety screening"));
            }
            Embedding vector = Embedding.from(new float[dimension]);
            return Response.from(Collections.nCopies(segments.size(), vector));
        });
    }

    private void insertWithoutVector(String text) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement("INSERT INTO embeddings"
                        + " (embedding_id, embedding, text, metadata) VALUES (?, NULL, ?, ?::jsonb)")) {
            statement.setObject(1, id);
            statement.setString(2, text);
            statement.setString(3, "{\"source\":\"remember-tool\",\"factHash\":\"" + id + "\"}");
            statement.executeUpdate();
        }
    }

    private long rowsWithoutVector() throws SQLException {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT count(*) FROM embeddings WHERE embedding IS NULL");
                ResultSet result = statement.executeQuery()) {
            result.next();
            return result.getLong(1);
        }
    }
}
