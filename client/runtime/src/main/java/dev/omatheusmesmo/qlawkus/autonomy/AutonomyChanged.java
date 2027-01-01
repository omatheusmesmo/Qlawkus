package dev.omatheusmesmo.qlawkus.autonomy;

/**
 * Fired after the owner paused or resumed autonomous work, and when the spending limit lets it go on, for what has to wake
 * up by itself. The other reason to wait may still hold, so ask {@link AutonomyGate#closed()} before starting.
 */
public record AutonomyChanged(boolean paused) {
}
