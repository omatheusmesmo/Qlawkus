package dev.omatheusmesmo.qlawkus.session;

/**
 * The only place that decides which conversation a turn belongs to. Every entry point asks it instead of
 * building a memory id of its own, so where a session is bound is decided once.
 *
 * <p>
 * Resolution reads and never records: a session is saved only by the feature that creates it.
 */
public interface SessionResolver {

    /**
     * The session {@code request} belongs to.
     *
     * @throws UnknownSessionException when the request names a session that does not exist or is closed
     */
    Session resolve(SessionRequest request);
}
