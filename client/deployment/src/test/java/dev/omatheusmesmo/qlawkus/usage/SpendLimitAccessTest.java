package dev.omatheusmesmo.qlawkus.usage;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;

@QuarkusTest
class SpendLimitAccessTest {

    private static final String LIMITS = "/api/admin/usage/limits";

    @Inject
    BeanManager beans;

    @Test
    void aLimitIsRefusedWhileNothingHasAPrice() {
        given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"perDay\": \"5\"}").put(LIMITS).then().statusCode(409)
                .body("error", containsString("qlawkus.cost.enabled=true"));
        given().auth().preemptive().basic("qlawkus", "qlawkus-test").get(LIMITS).then().statusCode(200)
                .body("possible", equalTo(false)).body("day.limit", nullValue())
                .body("backgroundStopped", equalTo(false));
    }

    @Test
    void noToolReachesTheLimits() {
        assertEquals(List.of(), beans.getBeans(Object.class, Any.Literal.INSTANCE).stream()
                .<Class<?>> map(bean -> bean.getBeanClass()).filter(type -> type.isAnnotationPresent(QlawTool.class))
                .filter(type -> Stream.concat(
                        Arrays.stream(type.getDeclaredConstructors()).flatMap(made -> Arrays.stream(made.getParameterTypes())),
                        Arrays.stream(type.getDeclaredFields()).map(field -> field.getType()))
                        .anyMatch(SpendGate.class::equals))
                .map(Class::getSimpleName).toList());
    }
}
