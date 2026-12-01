package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;

/**
 * One crew in the list. Carries the title and the counts only: a brief or a result is shown on the detail
 * page, never in the list.
 *
 * @param id       crew id, the detail page's address
 * @param title    the title the orchestrator gave, shown as text
 * @param state    {@code Running}, {@code Queued} or {@code Finished}
 * @param active   whether a worker is still queued or running
 * @param started  when the crew was put on the board
 * @param duration elapsed time, to now while active and to the last worker's end once finished
 * @param summary  worker counts by state, for example {@code 2 done, 1 running}
 * @param origin   where the crew was started from
 */
public record CrewRow(String id, String title, String state, boolean active, TimeLabel started, String duration,
        String summary, String origin) {
}
