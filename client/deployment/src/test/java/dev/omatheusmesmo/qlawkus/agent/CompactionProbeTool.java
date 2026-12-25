package dev.omatheusmesmo.qlawkus.agent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;

/** Test tool providing deterministic {@code fetchUrl} and {@code searchWeb} outputs for compaction tests. */
@QlawTool
@ApplicationScoped
public class CompactionProbeTool {

    static final Map<String, String> FETCH_OUTPUTS = new ConcurrentHashMap<>();
    static final Map<String, String> SEARCH_OUTPUTS = new ConcurrentHashMap<>();
    static final AtomicInteger FETCH_CALLS = new AtomicInteger();
    static final AtomicInteger SEARCH_CALLS = new AtomicInteger();

    static void reset() {
        FETCH_OUTPUTS.clear();
        SEARCH_OUTPUTS.clear();
        FETCH_CALLS.set(0);
        SEARCH_CALLS.set(0);
    }

    @Tool("Test probe: fetches deterministic content for a URL.")
    public String fetchUrl(String url) {
        FETCH_CALLS.incrementAndGet();
        return FETCH_OUTPUTS.getOrDefault(url, "");
    }

    @Tool("Test probe: returns deterministic search output for a query.")
    public String searchWeb(String query) {
        SEARCH_CALLS.incrementAndGet();
        return SEARCH_OUTPUTS.getOrDefault(query, "");
    }
}
