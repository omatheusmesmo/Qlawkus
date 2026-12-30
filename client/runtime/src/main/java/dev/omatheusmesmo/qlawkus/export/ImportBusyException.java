package dev.omatheusmesmo.qlawkus.export;

/** Another import runs, and two at once would save the same things twice. */
public class ImportBusyException extends RuntimeException {

    ImportBusyException() {
        super("Another import is running.");
    }
}
