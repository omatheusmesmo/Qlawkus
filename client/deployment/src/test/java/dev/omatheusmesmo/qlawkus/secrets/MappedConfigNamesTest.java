package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MappedConfigNamesTest {

    private final MappedConfigNames names = MappedConfigNames.classpath();

    @Test
    void aMisspeltPropertyUnderAMappedRootIsRejected() {
        assertTrue(names.rejects("qlawkus.shell.git-emial"));
    }

    @Test
    void aPropertyTheMappingDeclaresIsKept() {
        assertFalse(names.rejects("qlawkus.shell.git-email"));
    }

    @Test
    void aMapEntryIsKeptWhetherOrNotItsKeyIsQuoted() {
        assertFalse(names.rejects("qlawkus.shell.secret-env.GH_TOKEN"));
        assertFalse(names.rejects("qlawkus.shell.secret-env.\"GH_TOKEN\""));
    }

    @Test
    void aNameOutsideEveryMappedRootIsKept() {
        assertFalse(names.rejects("qlawkus.google-credential"));
        assertFalse(names.rejects("quarkus.langchain4j.openai.\"primary\".api-key"));
        assertFalse(names.rejects("fixture.alias"));
    }

    @Test
    void aFrameworkNameIsNeverRejectedSinceTheFrameworkOnlyWarnsAboutIt() {
        assertFalse(names.rejects("quarkus.datasource.brag.jdbc.url"));
        assertFalse(names.rejects("quarkus.datasource.\"brag\".jdbc.url"));
    }

    @Test
    void aRootWithoutAPropertyIsRejected() {
        assertTrue(names.rejects("qlawkus.shell"));
        assertTrue(names.rejects("qlawkus.shell.git-email.extra"));
    }
}
