package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import javax.sql.DataSource;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.usage.UsageKey;
import dev.omatheusmesmo.qlawkus.usage.UsageLog;
import dev.omatheusmesmo.qlawkus.usage.UsageOrigin;
import dev.omatheusmesmo.qlawkus.usage.UsageTotals;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgUsageLogTest {

    private static final LocalDate DAY = LocalDate.parse("2020-01-31");
    private static final UsageKey CHAT = new UsageKey(DAY, "primary", UsageOrigin.CHAT);
    private static final UsageKey CREW = new UsageKey(DAY, "secondary", UsageOrigin.CREW);

    @Inject
    UsageLog log;

    @Inject
    DataSource dataSource;

    @BeforeEach
    @AfterEach
    void emptyDay() throws Exception {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("DELETE FROM model_usage WHERE day = ?")) {
            statement.setObject(1, DAY);
            statement.executeUpdate();
        }
    }

    @Test
    void theDatabaseAddsToTheLineOfTheDay() {
        assertInstanceOf(PgUsageLog.class, ClientProxy.unwrap(log));

        log.add(Map.of(CHAT, new UsageTotals(1, 0, 1000, 900, 50, 10, 4, 1, new BigDecimal("0.0000012")), CREW,
                new UsageTotals(1, 1, 0, 0, 0, 0, BigDecimal.ZERO)));
        log.add(Map.of(CHAT, new UsageTotals(2, 1, 5, 0, 10, 1, 2, 1, new BigDecimal("0.25"))));

        assertEquals(Map.of(CHAT, new UsageTotals(3, 1, 1005, 900, 60, 11, 6, 2, new BigDecimal("0.2500012")), CREW,
                new UsageTotals(1, 1, 0, 0, 0, 0, BigDecimal.ZERO)), log.between(DAY, DAY));
        assertEquals(Map.of(), log.between(DAY.plusDays(1), DAY.plusDays(2)));
    }
}
