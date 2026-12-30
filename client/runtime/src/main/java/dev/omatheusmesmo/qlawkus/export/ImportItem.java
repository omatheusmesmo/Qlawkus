package dev.omatheusmesmo.qlawkus.export;

/**
 * One thing an archive holds, and what this agent does with it.
 *
 * @param name what the report calls it
 * @param skipped why it is not imported; {@code null} when it is, or when it is there already
 * @param save writes it; {@code null} when there is nothing to write
 */
record ImportItem(String name, String skipped, Runnable save) {

    static ImportItem add(String name, Runnable save) {
        return new ImportItem(name, null, save);
    }

    static ImportItem unchanged(String name) {
        return new ImportItem(name, null, null);
    }

    static ImportItem skip(String name, String reason) {
        return new ImportItem(name, reason, null);
    }
}
