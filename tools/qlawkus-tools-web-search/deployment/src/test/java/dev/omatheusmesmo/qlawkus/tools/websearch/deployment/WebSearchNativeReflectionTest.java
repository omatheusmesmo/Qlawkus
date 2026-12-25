package dev.omatheusmesmo.qlawkus.tools.websearch.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collection;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * Jackson instantiates the naming strategy a DTO declares with {@code @JsonNaming} by reflection. In a
 * native image that constructor exists only when it is registered, so registering the DTOs alone made
 * every search fail with "SnakeCaseStrategy has no default (no arg) constructor" while the JVM build
 * worked.
 */
class WebSearchNativeReflectionTest {

    @Test
    void everyNamingStrategyOfARegisteredResponseClassIsRegisteredToo() throws ClassNotFoundException {
        Collection<String> registered = new WebSearchProcessor().searchResponse().getClassNames();
        boolean anyNaming = false;

        for (String name : registered) {
            JsonNaming naming = Class.forName(name).getAnnotation(JsonNaming.class);
            if (naming != null) {
                anyNaming = true;
                assertTrue(registered.contains(naming.value().getName()),
                        name + " declares " + naming.value().getName() + ", which must be registered for reflection");
            }
        }
        assertTrue(anyNaming, "the SearXNG response classes are expected to declare @JsonNaming");
    }
}
