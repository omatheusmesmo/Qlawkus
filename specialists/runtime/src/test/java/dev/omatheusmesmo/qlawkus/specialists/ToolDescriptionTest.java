package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.model.output.structured.Description;

class ToolDescriptionTest {

    @Test
    void startCrewSaysWhenNotToUseItAndPointsToTheOtherTools() throws NoSuchMethodException {
        String description = description(CrewTools.class.getMethod("startCrew", String.class, List.class));

        assertTrue(description.contains("Do not use it"), description);
        assertTrue(description.contains("runSpecialists"), description);
        assertTrue(description.contains("scheduleTask"), description);
        assertTrue(description.contains("do not need each other's results"), description);
        assertTrue(
                description.contains(
                        "use after when a task needs another task's result; a task with after starts only when those finish"),
                description);
    }

    @Test
    void startCrewSaysAWorkerSeesNoneOfTheOwnersMemoryUnlessShared() throws NoSuchMethodException {
        String description = description(CrewTools.class.getMethod("startCrew", String.class, List.class));

        assertTrue(description.contains("none of the owner's memory"), description);
        assertTrue(description.contains("memory"), description);
    }

    @Test
    void startCrewAsksForOneSourceOrQuestionPerTaskSoEachFits() throws NoSuchMethodException {
        String description = description(CrewTools.class.getMethod("startCrew", String.class, List.class));

        assertTrue(description.contains("one page, file or question per task"), description);
    }

    @Test
    void aTaskLeavesTheModelOutUnlessTheOwnerAskedForATier() {
        String model = fieldDescription("model");
        String brief = fieldDescription("brief");

        assertTrue(model.contains("Leave out"), model);
        assertTrue(model.contains("only when the owner asked"), model);
        assertFalse(model.contains("Cheap"), model);
        assertTrue(brief.contains("nothing else"), brief);
    }

    private static String fieldDescription(String component) {
        try {
            return String.join(" ", CrewTask.class.getDeclaredField(component).getAnnotation(Description.class).value());
        } catch (NoSuchFieldException missing) {
            throw new AssertionError(missing);
        }
    }

    @Test
    void runSpecialistsPointsToStartCrewForLongWork() {
        String description = description(method(SpecialistTools.class, "runSpecialists"));

        assertTrue(description.contains("startCrew"), description);
    }

    @Test
    void noteToCrewClarifiesAgentAttributionAndDoesNotAnswerAskOwner() throws NoSuchMethodException {
        String description = description(CrewTools.class.getMethod("noteToCrew", String.class, String.class, String.class));

        assertTrue(description.contains("agent note"), description);
        assertTrue(description.contains("not an owner note"), description);
        assertTrue(description.contains("askOwner"), description);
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
