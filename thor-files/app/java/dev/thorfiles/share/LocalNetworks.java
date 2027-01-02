package dev.thorfiles.share;

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import dev.thorfiles.app.Deck;
import java.io.IOException;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Where others near by can reach this device: its Wi-Fi, its own hotspot, a cable. Never mobile data or a VPN. */
final class LocalNetworks {
    private LocalNetworks() {
    }

    /** Android's own list has no entry for the device's own hotspot, so it only says which cards to leave out. */
    static List<Local> now() throws IOException {
        Set<String> outside = outside();
        List<NetworkInterface> cards = new ArrayList<>();
        Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
        for (NetworkInterface card : all == null ? Collections.<NetworkInterface>emptyList() : Collections.list(all)) {
            String name = card.getName();
            // "v4-rmnet0" is what Android adds to "rmnet0" in a network that has only IPv6.
            if (!outside.contains(name.startsWith("v4-") ? name.substring(3) : name)) cards.add(card);
        }
        return Local.of(cards);
    }

    private static Set<String> outside() {
        Set<String> names = new HashSet<>();
        ConnectivityManager m = Deck.context().getSystemService(ConnectivityManager.class);
        for (Network n : m.getAllNetworks()) {
            NetworkCapabilities can = m.getNetworkCapabilities(n);
            LinkProperties link = m.getLinkProperties(n);
            if (can == null || link == null || link.getInterfaceName() == null) continue;
            if (can.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || can.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                names.add(link.getInterfaceName());
            }
        }
        return names;
    }
}
