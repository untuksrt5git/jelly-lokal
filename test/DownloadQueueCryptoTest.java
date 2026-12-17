package me.champdev.weblock;

import java.security.GeneralSecurityException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

public final class DownloadQueueCryptoTest {
    private static int failures;

    private static void check(boolean condition, String message) {
        if (!condition) {
            failures++;
            System.out.println("FAIL " + message);
        } else {
            System.out.println("ok " + message);
        }
    }

    private static void mustFail(String name, SecretKey key, String id, String field, String encrypted) {
        try {
            DownloadQueueCrypto.decrypt(key, id, field, encrypted);
            check(false, name);
        } catch (GeneralSecurityException expected) {
            check(true, name);
        }
    }

    public static void main(String[] args) throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();
        String url = "https://cdn.example/video.m3u8?token=secret&expires=123";
        String headers = "{\"Authorization\":\"Bearer sensitive-token\",\"Referer\":\"https://example.com/\"}";
        String encUrl = DownloadQueueCrypto.encrypt(key, "dlabc123", "url", url);
        String encHeaders = DownloadQueueCrypto.encrypt(key, "dlabc123", "headers", headers);

        check(DownloadQueueCrypto.decrypt(key, "dlabc123", "url", encUrl).equals(url), "URL round-trip");
        check(DownloadQueueCrypto.decrypt(key, "dlabc123", "headers", encHeaders).equals(headers), "headers round-trip");
        check(!encUrl.contains("secret") && !encHeaders.contains("sensitive-token"), "ciphertext hides input");
        mustFail("tampered ciphertext", key, "dlabc123", "url", encUrl.substring(0, encUrl.length() - 2) + "AA");
        mustFail("cross-item swap rejected", key, "dlother1", "url", encUrl);
        mustFail("cross-field swap rejected", key, "dlabc123", "headers", encUrl);
        mustFail("invalid item id rejected", key, "../item", "url", encUrl);
        mustFail("malformed envelope rejected", key, "dlabc123", "url", "dlq1.not-base64.not-base64");

        StringBuilder oversized = new StringBuilder();
        for (int i = 0; i < 8193; i++) oversized.append('x');
        try {
            DownloadQueueCrypto.encrypt(key, "dlabc123", "url", oversized.toString());
            check(false, "oversized URL rejected");
        } catch (GeneralSecurityException expected) {
            check(true, "oversized URL rejected");
        }
        if (failures != 0) throw new AssertionError(failures + " download crypto tests failed");
        System.out.println("all download queue crypto tests pass");
    }
}
