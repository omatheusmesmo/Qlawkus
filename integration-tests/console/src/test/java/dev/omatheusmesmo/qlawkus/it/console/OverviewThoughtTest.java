package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.cognition.StartupThought;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class OverviewThoughtTest {

    private static final String LOADER = "hx-get=\"/console/overview/thought\"";

    @InjectMock
    StartupThought thought;

    @Test
    void theOverviewLoadsTheThoughtOnceAndDoesNotWaitForIt() {
        when(thought.enabled()).thenReturn(true);

        assertThat(get("/console"), containsString(LOADER + " hx-trigger=\"load\""));

        verify(thought, never()).read();
    }

    @Test
    void theThoughtIsTextAndNeverMarkup() {
        when(thought.enabled()).thenReturn(true);
        when(thought.read()).thenReturn("Pronto <img src=x>");

        assertThat(get("/console/overview/thought"), containsString("Pronto &lt;img src=x&gt;"));
    }

    @Test
    void aModelThatFailsIsSaidInTheCard() {
        when(thought.enabled()).thenReturn(true);
        when(thought.read()).thenThrow(new IllegalStateException("no model answered"));

        assertThat(get("/console/overview/thought"), containsString("data-card-error"));
    }

    @Test
    void turnedOffItIsNotOnThePageAndNoModelIsCalled() {
        when(thought.enabled()).thenReturn(false);

        assertThat(get("/console"), not(containsString(LOADER)));
        assertThat(get("/console/overview/thought"), containsString("turned off"));

        verify(thought, never()).read();
    }

    @Test
    void theCardAsksForAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/overview/thought");
    }

    private static String get(String path) {
        return ConsoleAuth.session().get(path)
                .then().statusCode(200).extract().asString();
    }
}
