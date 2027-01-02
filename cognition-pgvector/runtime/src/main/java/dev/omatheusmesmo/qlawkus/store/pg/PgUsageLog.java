package dev.omatheusmesmo.qlawkus.store.pg;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.sql.DataSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.usage.UsageKey;
import dev.omatheusmesmo.qlawkus.usage.UsageLog;
import dev.omatheusmesmo.qlawkus.usage.UsageOrigin;
import dev.omatheusmesmo.qlawkus.usage.UsageTotals;

/** The usage totals in the {@code model_usage} table. The database adds, so two writers cannot lose a count. */
@ApplicationScoped
@Typed(PgUsageLog.class)
public class PgUsageLog implements UsageLog {

    private static final String ADD = """
            INSERT INTO model_usage AS stored (day, tier, origin, calls, calls_without_usage, input_tokens,
                                               cached_input_tokens, cache_write_input_tokens, output_tokens,
                                               thinking_tokens, priced_calls, estimated_cost)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (day, tier, origin) DO UPDATE
            SET calls = stored.calls + EXCLUDED.calls,
                calls_without_usage = stored.calls_without_usage + EXCLUDED.calls_without_usage,
                input_tokens = stored.input_tokens + EXCLUDED.input_tokens,
                cached_input_tokens = stored.cached_input_tokens + EXCLUDED.cached_input_tokens,
                cache_write_input_tokens = stored.cache_write_input_tokens + EXCLUDED.cache_write_input_tokens,
                output_tokens = stored.output_tokens + EXCLUDED.output_tokens,
                thinking_tokens = stored.thinking_tokens + EXCLUDED.thinking_tokens,
                priced_calls = stored.priced_calls + EXCLUDED.priced_calls,
                estimated_cost = stored.estimated_cost + EXCLUDED.estimated_cost
            """;
    private static final String BETWEEN = """
            SELECT day, tier, origin, calls, calls_without_usage, input_tokens, cached_input_tokens,
                   cache_write_input_tokens, output_tokens, thinking_tokens, priced_calls, estimated_cost
            FROM model_usage
            WHERE day BETWEEN ? AND ?
            """;

    private final Instance<DataSource> dataSources;

    protected PgUsageLog() {
        this(null);
    }

    @Inject
    public PgUsageLog(Instance<DataSource> dataSources) {
        this.dataSources = dataSources;
    }

    @Override
    @Transactional
    public void add(Map<UsageKey, UsageTotals> increments) {
        try (var connection = dataSources.get().getConnection(); var statement = connection.prepareStatement(ADD)) {
            for (Map.Entry<UsageKey, UsageTotals> increment : increments.entrySet()) {
                bind(statement, increment.getKey(), increment.getValue());
                statement.addBatch();
            }
            statement.executeBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save the usage totals in PostgreSQL", e);
        }
    }

    private static void bind(PreparedStatement statement, UsageKey key, UsageTotals totals) throws SQLException {
        statement.setObject(1, key.day());
        statement.setString(2, key.tier());
        statement.setString(3, key.origin().name());
        statement.setLong(4, totals.calls());
        statement.setLong(5, totals.callsWithoutUsage());
        statement.setLong(6, totals.inputTokens());
        statement.setLong(7, totals.cachedInputTokens());
        statement.setLong(8, totals.cacheWriteInputTokens());
        statement.setLong(9, totals.outputTokens());
        statement.setLong(10, totals.thinkingTokens());
        statement.setLong(11, totals.pricedCalls());
        statement.setBigDecimal(12, totals.estimatedCost());
    }

    @Override
    public SortedMap<UsageKey, UsageTotals> between(LocalDate from, LocalDate to) {
        try (var connection = dataSources.get().getConnection(); var statement = connection.prepareStatement(BETWEEN)) {
            statement.setObject(1, from);
            statement.setObject(2, to);
            SortedMap<UsageKey, UsageTotals> found = new TreeMap<>();
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    found.put(
                            new UsageKey(rows.getObject(1, LocalDate.class), rows.getString(2),
                                    UsageOrigin.valueOf(rows.getString(3))),
                            new UsageTotals(rows.getLong(4), rows.getLong(5), rows.getLong(6), rows.getLong(7),
                                    rows.getLong(8), rows.getLong(9), rows.getLong(10), rows.getLong(11),
                                    rows.getBigDecimal(12)));
                }
            }
            return found;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read the usage totals from PostgreSQL", e);
        }
    }
}
