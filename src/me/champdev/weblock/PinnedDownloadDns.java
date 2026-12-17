package me.champdev.weblock;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Returns only the exact addresses validated immediately before opening a download socket. */
final class PinnedDownloadDns {
    private final String hostname;
    private final List<InetAddress> addresses;

    PinnedDownloadDns(String hostname, InetAddress[] validatedAddresses) {
        if (hostname == null || hostname.trim().isEmpty()
                || validatedAddresses == null || validatedAddresses.length == 0)
            throw new IllegalArgumentException("A hostname and validated addresses are required");
        this.hostname = normalize(hostname);
        ArrayList<InetAddress> copy = new ArrayList<>();
        for (InetAddress address : validatedAddresses) {
            if (address == null) throw new IllegalArgumentException("Null validated address");
            copy.add(address);
        }
        this.addresses = Collections.unmodifiableList(copy);
    }

    List<InetAddress> lookup(String requestedHostname) throws UnknownHostException {
        if (requestedHostname == null || !hostname.equals(normalize(requestedHostname)))
            throw new UnknownHostException("No validated address set for requested host");
        return new ArrayList<>(addresses);
    }

    private static String normalize(String value) {
        String host = value.toLowerCase(java.util.Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return host;
    }
}
