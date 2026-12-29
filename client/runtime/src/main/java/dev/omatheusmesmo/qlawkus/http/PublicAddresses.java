package dev.omatheusmesmo.qlawkus.http;

import java.net.InetAddress;

/**
 * The one rule for which addresses are on the public internet. Everything else is refused to a request
 * that the model can steer: loopback, link-local (which holds the metadata service of a cloud), private,
 * carrier-grade NAT, multicast and reserved addresses, and an IPv4 of those kinds inside an IPv6 one.
 */
public final class PublicAddresses {

    private static final int FIRST_OCTET_MULTICAST_OR_RESERVED = 224;
    private static final int UNIQUE_LOCAL_MASK = 0xfe;
    private static final int UNIQUE_LOCAL_PREFIX = 0xfc;

    private PublicAddresses() {
    }

    /** Whether {@code address} is one a request for a public host must never reach. */
    public static boolean isPrivate(InetAddress address) {
        if (address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return isReservedV4(bytes[0] & 0xff, bytes[1] & 0xff, bytes[2] & 0xff);
        }
        if ((bytes[0] & UNIQUE_LOCAL_MASK) == UNIQUE_LOCAL_PREFIX) {
            return true;
        }
        if (isNat64(bytes)) {
            return isReservedV4(bytes[12] & 0xff, bytes[13] & 0xff, bytes[14] & 0xff);
        }
        if ((bytes[0] & 0xff) == 0x20 && (bytes[1] & 0xff) == 0x02) {
            return isReservedV4(bytes[2] & 0xff, bytes[3] & 0xff, bytes[4] & 0xff);
        }
        return false;
    }

    private static boolean isReservedV4(int first, int second, int third) {
        return first == 0
                || first == 127
                || first >= FIRST_OCTET_MULTICAST_OR_RESERVED
                || (first == 100 && second >= 64 && second <= 127)
                || (first == 192 && second == 0 && third == 0)
                || (first == 198 && (second == 18 || second == 19))
                || first == 10
                || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168)
                || (first == 169 && second == 254);
    }

    private static boolean isNat64(byte[] bytes) {
        if (bytes[0] != 0 || bytes[1] != 0x64 || (bytes[2] & 0xff) != 0xff || bytes[3] != (byte) 0x9b) {
            return false;
        }
        for (int i = 4; i < 12; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return true;
    }
}
