package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class TransientStateGuardTest {

    private final TransientStateGuard guard = TransientStateGuard.withDefaults();

    @Test
    void aStatementThatACommandLineToolIsNotAuthenticatedIsTransient() {
        assertTrue(guard.isTransient("The gh command line tool is not authenticated"));
    }

    @Test
    void aStatementAboutABuildOrAServiceRightNowIsTransient() {
        assertTrue(guard.isTransient("The build is currently failing"));
        assertTrue(guard.isTransient("The staging server was unreachable"));
        assertTrue(guard.isTransient("The API token has expired"));
    }

    @Test
    void aDurableFactAboutTheOwnerIsKept() {
        assertFalse(guard.isTransient("User's GitHub handle is omatheusmesmo"));
        assertFalse(guard.isTransient("User prefers the command line over a graphical client"));
        assertFalse(guard.isTransient("User is not available on Fridays"));
        assertFalse(guard.isTransient("User works with Java and Quarkus"));
    }

    @Test
    void matchingIgnoresCaseAndNeedsWholeWords() {
        assertTrue(guard.isTransient("THE BUILD IS FAILING"));
        assertFalse(guard.isTransient("User likes the rebuild is working idea"));
    }

    @Test
    void theListsAreConfigurable() {
        TransientStateGuard custom = new TransientStateGuard(List.of("printer"), List.of("jammed"));

        assertTrue(custom.isTransient("The printer is jammed"));
        assertFalse(custom.isTransient("The build is failing"));
    }

    @Test
    void emptyListsRejectNothing() {
        TransientStateGuard off = new TransientStateGuard(List.of(), List.of());

        assertFalse(off.isTransient("The gh command line tool is not authenticated"));
    }

    @Test
    void aNullOrBlankStatementIsNotTransient() {
        assertFalse(guard.isTransient(null));
        assertFalse(guard.isTransient("  "));
    }
}
