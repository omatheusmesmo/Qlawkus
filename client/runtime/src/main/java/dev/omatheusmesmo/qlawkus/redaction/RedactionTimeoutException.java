package dev.omatheusmesmo.qlawkus.redaction;

/**
 * A detector was cut off, because it ran past its time budget or out of stack, which is how a pattern that
 * backtracks catastrophically is stopped. The
 * message names the detector and never the text being scanned.
 */
public class RedactionTimeoutException extends RuntimeException {

    public RedactionTimeoutException(String detectorName, long budgetMillis) {
        super("Detector " + detectorName + " exceeded its budget of " + budgetMillis + " ms");
    }

    public RedactionTimeoutException(String detectorName) {
        super("Detector " + detectorName + " ran out of stack");
    }
}
