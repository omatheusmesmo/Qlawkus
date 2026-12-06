package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import java.util.List;

/**
 * One crew on its detail page and in the live fragment that polls it.
 *
 * @param id       crew id
 * @param title    the title, shown as text
 * @param state    {@code Running}, {@code Queued} or {@code Finished}
 * @param active   whether the page keeps polling and offers cancel
 * @param started  when the crew was put on the board
 * @param duration elapsed time, as on the list
 * @param summary  worker counts by state
 * @param origin   where the crew was started from
 * @param workers  each worker, in board order
 * @param notes    bounded recorded owner notes across the crew's workers
 */
public record CrewView(String id, String title, String state, boolean active, TimeLabel started, String duration,
        String summary, String origin, List<WorkerView> workers, List<NoteView> notes) {

    public CrewView {
        workers = List.copyOf(workers);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    public CrewView(String id, String title, String state, boolean active, TimeLabel started, String duration,
            String summary, String origin, List<WorkerView> workers) {
        this(id, title, state, active, started, duration, summary, origin, workers, List.of());
    }
}
