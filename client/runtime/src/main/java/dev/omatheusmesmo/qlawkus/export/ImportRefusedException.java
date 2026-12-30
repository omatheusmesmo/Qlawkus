package dev.omatheusmesmo.qlawkus.export;

/** The archive cannot be imported at all, and nothing was written. The message is for the owner. */
public class ImportRefusedException extends RuntimeException {

    ImportRefusedException(String message) {
        super(message);
    }
}
