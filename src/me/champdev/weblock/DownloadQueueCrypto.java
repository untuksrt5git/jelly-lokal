package me.champdev.weblock;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Authenticated, item- and field-bound encryption for saved download URLs and headers. */
final class DownloadQueueCrypto {
    private static final String PREFIX = "dlq1";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MAX_URL_CHARS = 8192;
    private static final int MAX_HEADERS_CHARS = 65536;

    private DownloadQueueCrypto() { }

    static String encrypt(SecretKey key, String itemId, String field, String plaintext)
            throws GeneralSecurityException {
        checkArguments(key, itemId, field, plaintext);
        int max = "url".equals(field) ? MAX_URL_CHARS : MAX_HEADERS_CHARS;
        if (plaintext.length() > max) throw new GeneralSecurityException("Download secret exceeds size limit");

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(aad(itemId, field));
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return PREFIX + "." + Base64.getEncoder().encodeToString(cipher.getIV())
                + "." + Base64.getEncoder().encodeToString(ciphertext);
    }

    static String decrypt(SecretKey key, String itemId, String field, String envelope)
            throws GeneralSecurityException {
        if (key == null || envelope == null || envelope.length() > MAX_HEADERS_CHARS * 2)
            throw new GeneralSecurityException("Invalid encrypted download value");
        byte[] aad = aad(itemId, field);
        String[] parts = envelope.split("\\.", -1);
        if (parts.length != 3 || !PREFIX.equals(parts[0]))
            throw new GeneralSecurityException("Unsupported encrypted download value");
        final byte[] iv;
        final byte[] ciphertext;
        try {
            iv = Base64.getDecoder().decode(parts[1]);
            ciphertext = Base64.getDecoder().decode(parts[2]);
        } catch (IllegalArgumentException malformed) {
            throw new GeneralSecurityException("Malformed encrypted download value", malformed);
        }
        if (iv.length != IV_BYTES || ciphertext.length < TAG_BITS / 8
                || ciphertext.length > MAX_HEADERS_CHARS * 4)
            throw new GeneralSecurityException("Invalid encrypted download payload size");

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(aad);
        byte[] plaintext = cipher.doFinal(ciphertext);
        String value = new String(plaintext, StandardCharsets.UTF_8);
        int max = "url".equals(field) ? MAX_URL_CHARS : MAX_HEADERS_CHARS;
        if (value.length() > max) throw new GeneralSecurityException("Decrypted download value exceeds size limit");
        return value;
    }

    private static void checkArguments(SecretKey key, String itemId, String field, String value)
            throws GeneralSecurityException {
        if (key == null || value == null) throw new GeneralSecurityException("Missing download encryption input");
        aad(itemId, field);
    }

    private static byte[] aad(String itemId, String field) throws GeneralSecurityException {
        if (itemId == null || !itemId.matches("[A-Za-z0-9_-]{1,48}")
                || !("url".equals(field) || "headers".equals(field)))
            throw new GeneralSecurityException("Invalid download encryption context");
        return ("JellyLokal.DownloadQueue.v1:" + itemId + ":" + field).getBytes(StandardCharsets.UTF_8);
    }
}
