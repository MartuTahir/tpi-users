package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * A set of network ranges (CIDR) whose requests may vouch for the client's
 * address through {@code X-Real-IP} or {@code X-Forwarded-For}. Anyone can send
 * those headers, so they only count when the TCP peer is one of these.
 *
 * <p>The comparison is bit by bit, so {@code /12}, {@code /22} and IPv6 ranges
 * all behave.
 */
// parse() explains the accepted syntax; that exceeds PMD's CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public final class TrustedProxies {

    /** Bits in a byte. */
    private static final int BITS_PER_BYTE = 8;

    /** All bits of a byte set, to build a prefix mask from. */
    private static final int BYTE_MASK = 0xFF;

    /** The ranges that are trusted. */
    private final List<Range> ranges;

    /**
     * One range.
     *
     * @param network the network address
     * @param prefixBits how many leading bits are fixed
     */
    private record Range(byte[] network, int prefixBits) { }

    private TrustedProxies(List<Range> trustedRanges) {
        this.ranges = trustedRanges;
    }

    /**
     * @param csv comma-separated ranges such as {@code 172.16.0.0/12,127.0.0.1}; a bare
     *            address is a single host; blank trusts nobody
     * @return the parsed set
     * @throws IllegalArgumentException when an entry is not an address or range: a
     *         security setting that is wrong must stop the service, not be ignored
     */
    public static TrustedProxies parse(String csv) {
        List<Range> parsed = new ArrayList<>();
        if (csv != null) {
            for (String entry : csv.split(",")) {
                if (!entry.isBlank()) {
                    parsed.add(range(entry.trim()));
                }
            }
        }
        return new TrustedProxies(List.copyOf(parsed));
    }

    /**
     * @param address a parsed address
     * @return {@code true} when it falls inside any of the ranges
     */
    public boolean contains(InetAddress address) {
        byte[] bytes = address.getAddress();
        return ranges.stream().anyMatch(range -> matches(range, bytes));
    }

    private static Range range(String entry) {
        int slash = entry.indexOf('/');
        String host = slash < 0 ? entry : entry.substring(0, slash);
        InetAddress network = IpLiteral.parse(host);
        if (network == null) {
            throw new IllegalArgumentException("Not an IP address or range: " + entry);
        }
        int maxBits = network.getAddress().length * BITS_PER_BYTE;
        int bits = maxBits;
        if (slash >= 0) {
            try {
                bits = Integer.parseInt(entry.substring(slash + 1).trim());
            } catch (NumberFormatException notANumber) {
                throw new IllegalArgumentException("Not an IP address or range: " + entry, notANumber);
            }
            if (bits < 0 || bits > maxBits) {
                throw new IllegalArgumentException("Prefix out of range: " + entry);
            }
        }
        return new Range(network.getAddress(), bits);
    }

    private static boolean matches(Range range, byte[] candidate) {
        if (candidate.length != range.network().length) {
            return false;
        }
        int fullBytes = range.prefixBits() / BITS_PER_BYTE;
        for (int index = 0; index < fullBytes; index++) {
            if (candidate[index] != range.network()[index]) {
                return false;
            }
        }
        int remaining = range.prefixBits() % BITS_PER_BYTE;
        if (remaining == 0) {
            return true;
        }
        int mask = (BYTE_MASK << (BITS_PER_BYTE - remaining)) & BYTE_MASK;
        return (candidate[fullBytes] & mask) == (range.network()[fullBytes] & mask);
    }
}
