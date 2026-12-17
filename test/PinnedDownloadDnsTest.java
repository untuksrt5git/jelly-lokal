package me.champdev.weblock;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

public final class PinnedDownloadDnsTest {
    private static int failures;

    private static void check(boolean condition, String message) {
        if (!condition) {
            failures++;
            System.out.println("FAIL " + message);
        } else {
            System.out.println("ok " + message);
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress validated = InetAddress.getByName("8.8.8.8");
        InetAddress secondValidated = InetAddress.getByName("1.1.1.1");
        PinnedDownloadDns pinned = new PinnedDownloadDns("cdn.example.", new InetAddress[]{validated, secondValidated});

        List<InetAddress> first = pinned.lookup("cdn.example");
        check(first.size() == 2 && first.get(0).equals(validated) && first.get(1).equals(secondValidated),
                "resolver returns exactly the vetted IP list");
        List<InetAddress> again = pinned.lookup("CDN.EXAMPLE.");
        check(again.equals(first), "later DNS changes cannot replace the pinned list");

        PinnedDownloadDns ipv6 = new PinnedDownloadDns("[2001:4860:4860::8888]",
                new InetAddress[]{InetAddress.getByName("2001:4860:4860::8888")});
        check(ipv6.lookup("2001:4860:4860::8888").size() == 1,
                "bracketed and unbracketed IPv6 host forms are equivalent");

        try {
            pinned.lookup("rebound.internal");
            check(false, "different hostname cannot reuse pinned IPs");
        } catch (UnknownHostException expected) {
            check(true, "different hostname cannot reuse pinned IPs");
        }
        if (failures != 0) throw new AssertionError(failures + " pinned DNS tests failed");
        System.out.println("all pinned DNS tests pass");
    }
}
