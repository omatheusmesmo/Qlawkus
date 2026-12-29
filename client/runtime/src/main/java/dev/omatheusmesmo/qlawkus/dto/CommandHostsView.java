package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/**
 * What commands can reach.
 *
 * @param reach ANYWHERE, LIST_BY_CONVENTION or LIST_ONLY, or null while the start is still finding out
 * @param hosts the list, which applies unless {@code reach} is ANYWHERE
 */
public record CommandHostsView(String reach, List<Host> hosts) {

    /**
     * @param source {@code configuration} or {@code owner}
     */
    public record Host(String host, String source) {
    }
}
