package me.champdev.weblock;

import java.net.URL;

public final class DownloadNetworkPolicyTest {
    private static int failures;

    private static void blocked(String name, String value) throws Exception {
        try {
            DownloadNetworkPolicy.validate(new URL(value));
            failures++;
            System.out.println("FAIL " + name + ": destination was allowed");
        } catch (SecurityException expected) {
            System.out.println("ok " + name);
        }
    }

    private static void allowed(String name, String value) throws Exception {
        try {
            DownloadNetworkPolicy.validate(new URL(value));
            System.out.println("ok " + name);
        } catch (Exception error) {
            failures++;
            System.out.println("FAIL " + name + ": " + error.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        blocked("public IPv4 cleartext HTTP", "https://8.8.8.8/");
        blocked("public hostname cleartext HTTP", "https://example.com/");
        blocked("IPv4 loopback", "https://127.0.0.1/");
        blocked("IPv4 shortened loopback notation", "https://127.1/");
        blocked("IPv4 integer loopback notation", "https://2130706433/");
        blocked("IPv4 hexadecimal loopback notation", "https://0x7f000001/");
        blocked("IPv4 octal loopback notation", "https://0177.0.0.1/");
        blocked("RFC1918 private address", "https://192.168.1.1/");
        blocked("shared address space", "https://100.64.0.1/");
        blocked("link local", "https://169.254.1.1/");
        blocked("documentation address", "https://192.0.2.1/");
        blocked("IETF special-use address", "https://192.0.0.8/");
        blocked("IETF protocol assignment network", "https://192.0.0.9/");
        allowed("adjacent public IPv4 range", "https://192.0.1.1/");
        blocked("deprecated 6to4 relay", "https://192.88.99.1/");
        blocked("AS112 IPv4 anycast 1", "https://192.31.196.1/");
        blocked("AS112 IPv4 anycast 2", "https://192.52.193.1/");
        blocked("AS112 IPv4 anycast 3", "https://192.175.48.1/");
        blocked("benchmarking network", "https://198.19.0.1/");
        blocked("TEST-NET-2 documentation", "https://198.51.100.1/");
        blocked("TEST-NET-3 documentation", "https://203.0.113.1/");
        blocked("reserved IPv4", "https://240.0.0.1/");
        blocked("IPv6 loopback", "https://[::1]/");
        blocked("IPv6 unique local", "https://[fc00::1]/");
        blocked("IPv6 scoped link-local", "https://[fe80::1%25lo]/");
        blocked("IPv6 scoped global literal", "https://[2001:4860:4860::8888%25lo]/");
        blocked("IPv6 documentation", "https://[2001:db8::1]/");
        blocked("IPv6 documentation allocation", "https://[3fff::1]/");
        blocked("IPv6 Teredo", "https://[2001::1]/");
        blocked("IPv6 IETF special-purpose range", "https://[2001:1::1]/");
        blocked("IPv6 benchmarking range", "https://[2001:2::1]/");
        blocked("IPv6 ORCHID range", "https://[2001:10::1]/");
        blocked("IPv6 6to4", "https://[2002::1]/");
        blocked("IPv6 SRv6 special-purpose range", "https://[5f00::1]/");
        blocked("IPv6 AS112 special-purpose range", "https://[2620:4f:8000::1]/");
        blocked("IPv6 non-global mapped range", "https://[::ffff:127.0.0.1]/");
        blocked("localhost name", "https://printer.localhost/");
        blocked("localdomain suffix", "https://printer.localdomain/");
        blocked("internal suffix", "https://nas.internal/");
        blocked("LAN suffix", "https://media.lan/");
        blocked("home.arpa suffix", "https://router.home.arpa/");
        blocked("onion suffix", "https://hidden.onion/");
        blocked("absolute localhost name", "https://localhost./");
        blocked("mixed-case local suffix with terminal dot", "https://printer.LOCAL./");
        blocked("reserved test suffix", "https://provider.test/");
        blocked("reserved invalid suffix", "https://provider.invalid/");
        blocked("URL credentials", "https://user:pass@example.com/");
        blocked("non HTTP scheme", "file:///etc/passwd");
        StringBuilder oversizedUrl = new StringBuilder("https://example.com/");
        for (int i = 0; i < 8200; i++) oversizedUrl.append('a');
        blocked("oversized URL", oversizedUrl.toString());
        allowed("public IPv4 literal", "https://8.8.8.8/");
        allowed("public IPv6 literal", "https://[2001:4860:4860::8888]/");
        if (failures != 0) throw new AssertionError(failures + " network guard tests failed");
        System.out.println("all network guard tests pass");
    }
}
