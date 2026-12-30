package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.quarkiverse.langchain4j.RegisterAiService;
import io.quarkus.arc.ClientProxy;
import io.quarkus.arc.Subclass;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The tools of the messaging agent are the ones {@link AgentService} declares. The build reads only that declaration, so a
 * tool that one of the two lacks would run without a known access class.
 */
@QuarkusTest
class DeclaredToolsTest {

    @Test
    void bothAgentsHaveTheSameTools() {
        Set<Class<?>> declared = Set.of(AgentService.class.getAnnotation(RegisterAiService.class).tools());
        Set<Class<?>> messaging = Arrays.stream(QlawkusAgent.cognitionTools()).map(DeclaredToolsTest::beanClass)
                .collect(Collectors.toSet());

        assertEquals(declared, messaging);
    }

    private static Class<?> beanClass(Object tool) {
        Object bean = ClientProxy.unwrap(tool);
        return bean instanceof Subclass ? bean.getClass().getSuperclass() : bean.getClass();
    }
}
