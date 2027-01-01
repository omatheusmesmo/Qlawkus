package dev.omatheusmesmo.qlawkus.waiting;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.empty;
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

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The waiting list belongs to the owner: no tool may read the dismissals or hide an item, or the model could
 * keep something from ever being seen. The list itself answers only to an authenticated caller.
 */
@QuarkusTest
class WaitingSourcesTest {

    @Inject
    BeanManager beans;

    @Test
    void noToolCanHideAnItemFromTheOwner() {
        assertEquals(Set.of(), dependantsOf(WaitingDismissals.class, type -> type.isAnnotationPresent(QlawTool.class)));
        assertEquals(Set.of(), dependantsOf(WaitingList.class, type -> type.isAnnotationPresent(QlawTool.class)));
    }

    @Test
    void theListIsPrivateToTheOwnerAndEverySourceAnswers() {
        given().get("/api/admin/waiting").then().statusCode(401);
        given().auth().preemptive().basic("qlawkus", "qlawkus-test").get("/api/admin/waiting")
                .then().statusCode(200).body("incomplete", empty());
    }

    private Set<String> dependantsOf(Class<?> dependency, Predicate<Class<?>> filter) {
        return beans.getBeans(Object.class, Any.Literal.INSTANCE).stream().<Class<?>> map(bean -> bean.getBeanClass())
                .filter(type -> type.getName().startsWith("dev.omatheusmesmo.qlawkus.")).filter(filter)
                .filter(type -> Stream.concat(
                        Arrays.stream(type.getDeclaredConstructors()).flatMap(made -> Arrays.stream(made.getParameterTypes())),
                        Arrays.stream(type.getDeclaredFields()).map(field -> field.getType())).anyMatch(dependency::equals))
                .map(Class::getSimpleName).collect(Collectors.toCollection(TreeSet::new));
    }
}
