package dev.omatheusmesmo.qlawkus.export;

/**
 * One thing an import deals with, and what it does with it.
 *
 * @param name what the report calls it
 * @param skipped why it is not imported; {@code null} when it is, or when it is there already
 * @param removes whether {@code change} takes it away from the agent
 * @param change what to do; {@code null} when there is nothing to do
 */
record ImportItem(String name, String skipped, boolean removes, Runnable change) {

    static ImportItem add(String name, Runnable save) {
        return new ImportItem(name, null, false, save);
    }

    static ImportItem remove(String name, Runnable delete) {
        return new ImportItem(name, null, true, delete);
    }

    static ImportItem unchanged(String name) {
        return new ImportItem(name, null, false, null);
    }

    static ImportItem skip(String name, String reason) {
        return new ImportItem(name, reason, false, null);
    }

    /** Something only the owner decides, so all the import does is to ask. */
    static ImportItem ask(String name, String reason, Runnable question) {
        return new ImportItem(name, reason, false, question);
    }
}
