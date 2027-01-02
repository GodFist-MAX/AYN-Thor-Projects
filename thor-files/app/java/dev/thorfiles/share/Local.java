package dev.thorfiles.share;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** An address of this device in a local network, and who else is in that network. */
public final class Local {
    public final InetAddress address;
    private final int bits;

    /** @param bits how many bits at the start are the same for all devices in the network */
    public Local(InetAddress address, int bits) {
        this.address = address;
        this.bits = bits;
    }

    boolean near(InetAddress other) {
        byte[] a = address.getAddress(), b = other.getAddress();
        if (a.length != b.length || bits <= 0) return false;
        for (int i = 0; i < Math.min(bits, a.length * 8); i++) {
            if (((a[i >> 3] ^ b[i >> 3]) >> (7 - (i & 7)) & 1) != 0) return false;
        }
        return true;
    }

    /** As it stands in a web address. */
    String host() {
        String s = address.getHostAddress();
        int zone = s.indexOf('%');
        if (zone >= 0) s = s.substring(0, zone);
        return s.indexOf(':') >= 0 ? "[" + s + "]" : s;
    }

    /** The addresses that devices near by can reach: IPv4, and IPv6 only for a card without it. */
    public static List<Local> of(Collection<NetworkInterface> cards) throws IOException {
        List<Local> all = new ArrayList<>();
        for (NetworkInterface card : cards) {
            if (!card.isUp() || card.isLoopback() || card.isPointToPoint()) continue;
            List<Local> four = new ArrayList<>(), six = new ArrayList<>();
            for (InterfaceAddress a : card.getInterfaceAddresses()) {
                if (a == null || a.getAddress() == null) continue;
                Local l = new Local(a.getAddress(), a.getNetworkPrefixLength());
                if (a.getAddress() instanceof Inet4Address) four.add(l);
                else if (!a.getAddress().isLinkLocalAddress() && six.isEmpty()) six.add(l);
            }
            all.addAll(four.isEmpty() ? six : four);
        }
        return all;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Local && ((Local) o).address.equals(address) && ((Local) o).bits == bits;
    }

    @Override
    public int hashCode() {
        return address.hashCode() * 31 + bits;
    }

    @Override
    public String toString() {
        return host() + "/" + bits;
    }
}
