package dev.omatheusmesmo.qlawkus.tools.websearch;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** Captures the WARN and DEBUG records the web search tool writes while a test runs. */
final class WebSearchLogCapture implements AutoCloseable {

    private static final String PACKAGE = "dev.omatheusmesmo.qlawkus.tools.websearch";

    record Line(Level level, String message) {
    }

    private final List<Line> lines = new CopyOnWriteArrayList<>();
    private final Logger packageLogger = Logger.getLogger(PACKAGE);
    private final Level previous;
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            String logger = record.getLoggerName();
            if (logger != null && logger.startsWith(PACKAGE)) {
                lines.add(new Line(record.getLevel(), record.getMessage()));
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    WebSearchLogCapture() {
        previous = packageLogger.getLevel();
        handler.setLevel(Level.ALL);
        packageLogger.setLevel(Level.ALL);
        packageLogger.addHandler(handler);
    }

    List<Line> lines() {
        return List.copyOf(lines);
    }

    List<Line> warnings() {
        return lines.stream().filter(line -> line.level().intValue() >= Level.WARNING.intValue()).toList();
    }

    @Override
    public void close() {
        packageLogger.removeHandler(handler);
        packageLogger.setLevel(previous);
    }
}
