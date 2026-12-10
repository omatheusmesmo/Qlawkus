package dev.omatheusmesmo.qlawkus.tool.shell;

/**
 * Writes the elapsed time of a job the way people say it ({@code 4m12s}), for the line the owner is sent when a
 * job finishes and for the console. Whole seconds only: a job's time is not precise to the millisecond.
 */
public final class JobDurations {

    private JobDurations() {
    }

    public static String format(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        long hours = seconds / 3600;
        long minutes = seconds % 3600 / 60;
        long rest = seconds % 60;
        if (hours > 0) {
            return hours + "h" + minutes + "m" + rest + "s";
        }
        if (minutes > 0) {
            return minutes + "m" + rest + "s";
        }
        return rest + "s";
    }
}
