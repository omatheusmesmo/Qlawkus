package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.crew.CrewNoteDelivery;

/** Bridges the core {@link CrewNoteDelivery} SPI to {@link CrewService}. */
@ApplicationScoped
public class SpecialistsCrewNoteDelivery implements CrewNoteDelivery {

    private final CrewService crews;

    @Inject
    public SpecialistsCrewNoteDelivery(CrewService crews) {
        this.crews = crews;
    }

    @Override
    public List<CrewNoteDelivery.Note> drainPendingNotes(String conversationId) {
        return crews.drainPendingNotes(conversationId).stream()
                .map(note -> new CrewNoteDelivery.Note(note.text(),
                        CrewNoteDelivery.Note.normalizeActor(note.actor())))
                .toList();
    }
}
