package dev.omatheusmesmo.qlawkus.autonomy;

/** Fired after the owner paused or resumed autonomous work, for what has to wake up by itself. */
public record AutonomyChanged(boolean paused) {
}
