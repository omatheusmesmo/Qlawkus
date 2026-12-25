package dev.omatheusmesmo.qlawkus.messaging.approval;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * Remembers which requests each batch card was sent for, so the Approve all and Deny all buttons, which carry only
 * the first request's id to fit a platform's payload limit, can be expanded back into one decision per request.
 * It lives in memory and keeps the most recent {@link #MAX_BATCHES} batches: after a restart an old batch is no
 * longer known, and pressing its button is answered with the individual commands to use instead.
 */
@ApplicationScoped
public class ApprovalBatches {

    static final int MAX_BATCHES = 256;

    private final Map<String, List<String>> batches = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<String>> eldest) {
            return size() > MAX_BATCHES;
        }
    };

    /** Records that the batch led by {@code leadId} covers {@code requestIds}. */
    public synchronized void register(String leadId, List<String> requestIds) {
        batches.put(leadId, List.copyOf(requestIds));
    }

    /** The request ids of the batch led by {@code leadId}, or none when it is not known. */
    public synchronized List<String> members(String leadId) {
        return batches.getOrDefault(leadId, List.of());
    }
}
