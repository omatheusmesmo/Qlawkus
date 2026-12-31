package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;

class McpServerCatalogTest {
    private static final String DOCS = """
            {"id":"docs","name":"Docs","description":"Search documentation","transport":"HTTP",
             "url":"https://docs.example.org/mcp","credentials":[],"access":["READ"],
             "source":"https://example.org/source","checked":"2026-12-01"}
            """;

    @Test
    void mergesDistinctServersWithoutReplacingAnEarlierEndpoint() {
        var warnings = new ArrayList<String>();
        var catalog = new McpServerCatalog(new JsonMapper(), warnings::add);
        catalog.add(McpServerCatalog.BUILTIN, "[" + DOCS + "]");
        catalog.add(McpServerCatalog.EXTRA, "[" + DOCS.replace("docs.example.org", "other.example.org") + ","
                + DOCS.replace("\"docs\"", "\"search\"") + "]");
        assertEquals(List.of("docs", "search"), catalog.entries().stream().map(entry -> entry.id()).toList());
        assertEquals("https://docs.example.org/mcp", catalog.entries().getFirst().url());
        assertEquals(List.of("Skipping duplicate MCP catalog entry 1 in " + McpServerCatalog.EXTRA), warnings);
    }

    @Test
    void skipsOnlyMalformedEntriesWithoutLoggingTheirContents() {
        var warnings = new ArrayList<String>();
        var catalog = new McpServerCatalog(new JsonMapper(), warnings::add);
        catalog.add(McpServerCatalog.EXTRA, "[" + DOCS.replace("docs.example.org", "private-value@docs.example.org") + ","
                + DOCS.replace("\"name\"", "\"unknown\"") + "," + DOCS + "]");
        assertEquals(1, catalog.entries().size());
        assertEquals(2, warnings.size());
        assertTrue(warnings.getFirst().contains("entry 1 in " + McpServerCatalog.EXTRA));
        assertTrue(warnings.getLast().contains("entry 2 in " + McpServerCatalog.EXTRA));
        assertFalse(warnings.toString().contains("private-value"));
    }

    @Test
    void malformedDocumentsAndMisleadingDisplayTextDoNotHideLaterServers() {
        var warnings = new ArrayList<String>();
        var catalog = new McpServerCatalog(new JsonMapper(), warnings::add);
        catalog.add(McpServerCatalog.EXTRA, "[");
        catalog.add(McpServerCatalog.EXTRA, "{}");
        catalog.add(McpServerCatalog.EXTRA, "[" + DOCS.replace("Docs", "Docs" + Character.toString(0x202e)) + "]");
        catalog.add(McpServerCatalog.BUILTIN, "[" + DOCS + "]");
        assertEquals(3, warnings.size());
        assertTrue(warnings.stream().allMatch(warning -> warning.contains(McpServerCatalog.EXTRA)));
        assertEquals("Docs", catalog.entries().getFirst().name());
    }

    @Test
    void resourceWarningsIdentifyTheClasspathResourceAndDoNotLogContents(@TempDir Path root) throws Exception {
        var first = root.resolve("first");
        var second = root.resolve("second");
        var third = root.resolve("third");
        for (var directory : List.of(first, second, third)) {
            Files.createDirectories(directory.resolve(McpServerCatalog.EXTRA).getParent());
        }
        Files.writeString(first.resolve(McpServerCatalog.EXTRA), "[private-value");
        Files.writeString(second.resolve(McpServerCatalog.EXTRA), "x".repeat(256 * 1024 + 1));
        Files.writeString(third.resolve(McpServerCatalog.EXTRA), "[" + DOCS + "]");
        var warnings = new ArrayList<String>();
        var catalog = new McpServerCatalog(new JsonMapper(), warnings::add);
        var original = Thread.currentThread().getContextClassLoader();
        try (var loader = new URLClassLoader(new URL[] { first.toUri().toURL(), second.toUri().toURL(),
                third.toUri().toURL() }, null)) {
            Thread.currentThread().setContextClassLoader(loader);
            catalog.readResources(McpServerCatalog.EXTRA);
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
        assertEquals(List.of("Skipping malformed MCP catalog " + McpServerCatalog.EXTRA + " (resource 1)",
                "Skipping oversized MCP catalog " + McpServerCatalog.EXTRA + " (resource 2)"), warnings);
        assertEquals("docs", catalog.entries().getFirst().id());
        assertFalse(warnings.toString().contains("private-value"));
        assertFalse(warnings.toString().contains(root.toString()));
    }

    @Test
    void rejectsInvalidConnectionIdsTypesCredentialsAndCommands() {
        var warnings = new ArrayList<String>();
        var catalog = new McpServerCatalog(new JsonMapper(), warnings::add);
        var bad = List.of(
                DOCS.replace("\"docs\"", "\"bad id\""),
                DOCS.replace("\"Docs\"", "42"),
                DOCS.replace("\"READ\"", "0"),
                DOCS.replace("\"credentials\":[]",
                        "\"credentials\":[{\"name\":\"Host\",\"secret\":true,\"instructions\":\"Token\"}]"),
                DOCS.replace("\"credentials\":[]",
                        "\"credentials\":[{\"name\":\"Authorization\",\"secret\":false,\"instructions\":\"Token\"}]"),
                DOCS.replace("HTTP", "STDIO").replace("\"url\":\"https://docs.example.org/mcp\"", "\"command\":[\"cmd\",42]"));
        bad.forEach(item -> catalog.add(McpServerCatalog.EXTRA, "[" + item + "]"));
        assertTrue(catalog.entries().isEmpty());
        assertEquals(bad.size(), warnings.size());
    }
}
