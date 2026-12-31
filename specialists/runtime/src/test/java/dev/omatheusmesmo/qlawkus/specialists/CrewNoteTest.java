package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CrewNoteTest {

    @ParameterizedTest
    @CsvSource({ ",owner,true", "'  ',owner,true", "owner,owner,true", "messaging:telegram:42,messaging:telegram:42,true",
            "console:admin,console:admin,true", "agent,agent,false" })
    void aNoteSaysWhetherTheOwnerWroteIt(String actor, String kept, boolean owner) {
        CrewNote note = new CrewNote("n1", "Focus on pricing.", NoteStatus.QUEUED, Instant.EPOCH, null, actor);

        assertEquals(kept, note.actor());
        assertEquals(owner, note.isOfTheOwner());
    }
}
