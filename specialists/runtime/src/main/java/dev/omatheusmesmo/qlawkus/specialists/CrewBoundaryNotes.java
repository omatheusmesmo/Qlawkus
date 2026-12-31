package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes;

/** The notes that wait for the running worker of a crew. */
@ApplicationScoped
public class CrewBoundaryNotes implements BoundaryNotes {

    private final CrewService crews;

    @Inject
    public CrewBoundaryNotes(CrewService crews) {
        this.crews = crews;
    }

    @Override
    public List<Note> drain(String conversationId) {
        return crews.drainPendingNotes(conversationId).stream()
                .map(note -> new Note(note.isOfTheOwner() ? Author.OWNER : Author.AGENT, note.text()))
                .toList();
    }
}
