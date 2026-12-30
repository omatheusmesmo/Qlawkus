package dev.omatheusmesmo.qlawkus.export;

/** Something runs that the import would get in the way of. The message is for the owner. */
public class ImportBusyException extends RuntimeException {

    ImportBusyException(String message) {
        super(message);
    }
}
