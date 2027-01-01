package dev.omatheusmesmo.qlawkus.autonomy;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
class AutonomySourcesTest {

    private static final String BASE = "/api/admin/autonomy";

    @Inject
    AutonomyPause pause;

    @Inject
    BeanManager beans;

    @AfterEach
    void resume() {
        pause.resume();
    }

    @Test
    void theOwnerPausesAndResumesOverRest() {
        owner().post(BASE + "/pause").then().statusCode(200).body("paused", equalTo(true));
        owner().get(BASE).then().statusCode(200).body("paused", equalTo(true));
        owner().post(BASE + "/resume").then().statusCode(200).body("paused", equalTo(false));
    }

    @Test
    void anAnonymousCallerCanDoNeither() {
        given().post(BASE + "/pause").then().statusCode(401);
        given().post(BASE + "/resume").then().statusCode(401);
        given().get(BASE).then().statusCode(401);
    }

    @Test
    void thePauseMessageIsAnsweredWithoutTheModel() {
        owner().contentType("application/json").body("{\"message\": \"/pause\"}").post("/api/chat/sync")
                .then().statusCode(200).body(startsWith("Autonomous work is paused."));

        assertEquals(true, pause.paused());
    }

    /**
     * A class that is new here starts turns of the agent. Decide whether it does so by itself, and if it does, let it
     * ask {@link AutonomyGate} first and add a test for it.
     */
    @Test
    void everythingThatRunsTheAgentIsKnown() {
        assertEquals(Set.of("ApprovalResumeListener", "DynamicTaskScheduler", "OAuthRetryListener", "RoutineRunner",
                "SessionMessages"),
                dependantsOf(AgentRunner.class, type -> !type.getSimpleName().endsWith("Test")));
    }

    @Test
    void noToolCanChangeThePause() {
        assertEquals(Set.of(), dependantsOf(AutonomyPause.class, type -> type.isAnnotationPresent(QlawTool.class)));
    }

    @Test
    void noToolCanCreateOrEndAGrant() {
        assertEquals(Set.of(), dependantsOf(TemporaryGrants.class, type -> type.isAnnotationPresent(QlawTool.class)));
    }

    private Set<String> dependantsOf(Class<?> dependency, Predicate<Class<?>> filter) {
        return beans.getBeans(Object.class, Any.Literal.INSTANCE).stream().<Class<?>> map(bean -> bean.getBeanClass())
                .filter(type -> type.getName().startsWith("dev.omatheusmesmo.qlawkus.")).filter(filter)
                .filter(type -> Stream.concat(
                        Arrays.stream(type.getDeclaredConstructors()).flatMap(made -> Arrays.stream(made.getParameterTypes())),
                        Arrays.stream(type.getDeclaredFields()).map(field -> field.getType())).anyMatch(dependency::equals))
                .map(Class::getSimpleName).collect(Collectors.toCollection(TreeSet::new));
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }
}
