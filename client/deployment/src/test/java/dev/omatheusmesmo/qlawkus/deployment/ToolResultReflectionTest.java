package dev.omatheusmesmo.qlawkus.deployment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.jboss.jandex.Index;
import org.jboss.jandex.Indexer;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.review.CodeQualityAnalysisTool;
import dev.omatheusmesmo.qlawkus.tool.review.CodeQualityContext;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;

/**
 * A tool result is serialized by Jackson before it goes back to the model. In a native image a record
 * that is not registered for reflection throws "Record components not available", which fails the whole
 * turn. Results live in many packages (CodeQualityContext is in tool.review), so registering by package
 * misses them; this pins that every result type of a tool, its type arguments and the records it holds
 * are registered.
 */
class ToolResultReflectionTest {

    @Test
    void theResultOfEveryToolIsRegisteredWhateverItsPackage() throws IOException {
        Set<String> names = registered(CodeQualityAnalysisTool.class, CodeQualityContext.class,
                ListingTool.class, Entry.class, Detail.class);

        assertTrue(names.contains(CodeQualityContext.class.getName()), names.toString());
        assertTrue(names.contains(Entry.class.getName()), "a List type argument is registered: " + names);
        assertTrue(names.contains(Detail.class.getName()), "a record held by a result is registered: " + names);
        assertFalse(names.contains(String.class.getName()), "JDK types need no registration: " + names);
    }

    @Test
    void aToolOutsideAQlawToolBeanIsLeftAlone() throws IOException {
        Set<String> names = registered(UnmarkedTool.class, Entry.class, Detail.class);

        assertFalse(names.contains(Entry.class.getName()), names.toString());
    }

    private static Set<String> registered(Class<?>... classes) throws IOException {
        Indexer indexer = new Indexer();
        for (Class<?> type : classes) {
            try (InputStream in = type.getClassLoader()
                    .getResourceAsStream(type.getName().replace('.', '/') + ".class")) {
                indexer.index(in);
            }
        }
        Index index = indexer.complete();
        ReflectiveClassBuildItem item = new ClientProcessor()
                .registerToolResultsForReflection(new CombinedIndexBuildItem(index, index));
        assertTrue(item.getClassNames().isEmpty() || item.isMethods() && item.isFields(),
                "Jackson reads the accessors and fields of a record");
        return new TreeSet<>(item.getClassNames());
    }

    record Detail(String text) {
    }

    record Entry(String name, Detail detail) {
    }

    @QlawTool
    static class ListingTool {

        @Tool("lists entries")
        public List<Entry> list() {
            return List.of();
        }

        @Tool("says hello")
        public String hello() {
            return "hello";
        }
    }

    static class UnmarkedTool {

        @Tool("lists entries")
        public List<Entry> list() {
            return List.of();
        }
    }
}
