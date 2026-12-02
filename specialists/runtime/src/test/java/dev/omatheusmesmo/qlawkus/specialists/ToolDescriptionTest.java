package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.agent.tool.Tool;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolDescriptionTest {

    @Test
    void startCrewSaysWhenNotToUseItAndPointsToTheOtherTools() throws NoSuchMethodException {
        String description = description(CrewTools.class.getMethod("startCrew", String.class, List.class));

        assertTrue(description.contains("Do not use it"), description);
        assertTrue(description.contains("runSpecialists"), description);
        assertTrue(description.contains("scheduleTask"), description);
        assertTrue(description.contains("do not need each other's results"), description);
        assertTrue(description.contains("use after when a task needs another task's result; a task with after starts only when those finish"),
                description);
    }

    @Test
    void startCrewSaysAWorkerSeesNoneOfTheOwnersMemoryUnlessShared() throws NoSuchMethodException {
        String description = description(CrewTools.class.getMethod("startCrew", String.class, List.class));

        assertTrue(description.contains("none of the owner's memory"), description);
        assertTrue(description.contains("memory"), description);
    }

    @Test
    void runSpecialistsPointsToStartCrewForLongWork() {
        String description = description(method(SpecialistTools.class, "runSpecialists"));

        assertTrue(description.contains("startCrew"), description);
    }

    private static Method method(Class<?> type, String name) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        throw new AssertionError("No method " + name + " on " + type.getSimpleName());
    }

    private static String description(Method method) {
        return String.join("", method.getAnnotation(Tool.class).value());
    }
}
