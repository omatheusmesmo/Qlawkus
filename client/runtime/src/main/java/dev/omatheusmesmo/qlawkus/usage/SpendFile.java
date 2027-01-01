package dev.omatheusmesmo.qlawkus.usage;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The limits the owner set while the agent runs, and which notices were sent. It is a file on every backend, so that a
 * limit holds when the database is down.
 */
final class SpendFile {

    static final String NAME = "spend.json";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** How far a period got, in the order in which the notices are sent. */
    enum Level {
        WARNING,
        LIMIT
    }

    /** The last notice of a period, such as the warning for {@code 2027-01-31}. */
    record Told(String period, Level level) {

        boolean covers(String current, Level reached) {
            return period.equals(current) && level.compareTo(reached) >= 0;
        }
    }

    /** {@code limits} is null while the configuration decides. */
    record State(SpendLimits limits, Map<SpendPeriod, Told> told, boolean unreadable) {

        static final State NEW = new State(null, Map.of(), false);

        /** New limits forget the notices, because the same sum is another part of them. */
        State with(SpendLimits changed) {
            return new State(changed, Map.of(), false);
        }

        State with(SpendPeriod period, Told notice) {
            Map<SpendPeriod, Told> next = new EnumMap<>(SpendPeriod.class);
            next.putAll(told);
            next.put(period, notice);
            return new State(limits, Map.copyOf(next), unreadable);
        }
    }

    private final Path file;

    SpendFile(Path file) {
        this.file = file;
    }

    State read() {
        if (Files.notExists(file)) {
            return State.NEW;
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file));
            JsonNode limits = root.path("limits");
            Map<SpendPeriod, Told> told = new EnumMap<>(SpendPeriod.class);
            for (SpendPeriod period : SpendPeriod.values()) {
                JsonNode notice = root.path("told").path(period.label());
                if (notice.isObject()) {
                    told.put(period, new Told(notice.required("period").stringValue(),
                            Level.valueOf(notice.required("level").stringValue())));
                }
            }
            return new State(limits.isObject() ? new SpendLimits(amount(limits, "perDay"), amount(limits, "perMonth")) : null,
                    Map.copyOf(told), false);
        } catch (IOException | RuntimeException e) {
            Log.warnf("The spending limits at %s cannot be read (%s), so background work waits until the owner sets them again",
                    file, e.getClass().getSimpleName());
            return new State(null, Map.of(), true);
        }
    }

    void write(State state) {
        ObjectNode root = JSON.createObjectNode();
        if (state.limits() != null) {
            ObjectNode limits = root.putObject("limits");
            put(limits, "perDay", state.limits().perDay());
            put(limits, "perMonth", state.limits().perMonth());
        }
        ObjectNode told = root.putObject("told");
        state.told().forEach((period, notice) -> told.putObject(period.label()).put("period", notice.period())
                .put("level", notice.level().name()));
        AtomicFiles.write(file, JSON.writeValueAsString(root));
    }

    private static void put(ObjectNode node, String name, BigDecimal amount) {
        if (amount != null) {
            node.put(name, amount.toPlainString());
        }
    }

    private static BigDecimal amount(JsonNode node, String name) {
        return node.hasNonNull(name) ? new BigDecimal(node.get(name).stringValue()) : null;
    }
}
