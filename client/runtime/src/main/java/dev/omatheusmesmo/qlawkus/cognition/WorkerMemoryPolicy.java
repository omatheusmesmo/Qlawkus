package dev.omatheusmesmo.qlawkus.cognition;

/**
 * Whether a conversation may see one slice of the owner's memory. Only crew worker conversations are ever
 * narrowed; the specialists extension answers for them from the worker's grant.
 */
@FunctionalInterface
public interface WorkerMemoryPolicy {

    boolean allows(String memoryId, MemorySlice slice);
}
