package dev.omatheusmesmo.qlawkus.model;

/**
 * No summary could be written, for a reason the owner can act on. The message is written here and never carries
 * conversation or provider text, so it is safe to log.
 */
public class SummaryUnavailableException extends IllegalStateException {

    public SummaryUnavailableException(String reason) {
        super(reason);
    }
}
