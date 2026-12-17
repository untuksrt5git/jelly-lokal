package me.champdev.weblock;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Small Android-Keystore-backed store for account tokens. */
final class SecretStore {
    private static final String PREFS = "secure_secrets";
    // Keep this established alias: existing installs use it to decrypt their saved Jellyfin token.
    private static final String ALIAS = "StreamHub.Jellyfin.Token.v1";
    private static final int TAG_BITS = 128;
    private static final int MAX_SECRET_CHARS = 65536;
    private static final String AAD_PREFIX = "JellyLokal.SecretStore.v1:";

    private SecretStore() { }

    private static byte[] associatedData(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_.-]{1,64}"))
            throw new IllegalArgumentException("Invalid secret name");
        return (AAD_PREFIX + name).getBytes(StandardCharsets.UTF_8);
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    static synchronized void put(Context context, String name, String value) throws Exception {
        if (context == null || value == null || value.length() > MAX_SECRET_CHARS)
            throw new IllegalArgumentException("Invalid secret value");
        byte[] aad = associatedData(name);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(aad);
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        SharedPreferences.Editor edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        edit.putString(name + ".iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
        edit.putString(name + ".data", Base64.encodeToString(encrypted, Base64.NO_WRAP));
        if (!edit.commit()) throw new IllegalStateException("Could not persist encrypted secret");
    }

    static synchronized String get(Context context, String name) {
        if (context == null) return "";
        final byte[] aad;
        try { aad = associatedData(name); }
        catch (RuntimeException invalidName) { return ""; }
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String iv = prefs.getString(name + ".iv", "");
        String data = prefs.getString(name + ".data", "");
        if (iv.isEmpty() || data.isEmpty() || iv.length() > 128 || data.length() > MAX_SECRET_CHARS * 2) return "";
        try {
            byte[] nonce = Base64.decode(iv, Base64.NO_WRAP);
            byte[] encrypted = Base64.decode(data, Base64.NO_WRAP);
            if (nonce.length != 12 || encrypted.length < TAG_BITS / 8) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception currentFormatFailure) {
            // Older app builds encrypted values without AAD. Accept that legacy
            // format only as a migration path, then immediately bind the value
            // to its preference name so ciphertext cannot be swapped between keys.
            try {
                byte[] nonce = Base64.decode(iv, Base64.NO_WRAP);
                byte[] encrypted = Base64.decode(data, Base64.NO_WRAP);
                if (nonce.length != 12 || encrypted.length < TAG_BITS / 8) return "";
                Cipher legacy = Cipher.getInstance("AES/GCM/NoPadding");
                legacy.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, nonce));
                String value = new String(legacy.doFinal(encrypted), StandardCharsets.UTF_8);
                try { put(context, name, value); }
                catch (Exception migrationFailure) { android.util.Log.w("SecretStore", "Could not upgrade encrypted secret format"); }
                return value;
            } catch (Exception invalidOrUnavailableKey) {
                // Fail closed. Never fall back to a plaintext copy of the secret.
                return "";
            }
        }
    }

    static synchronized void remove(Context context, String name) {
        try { associatedData(name); }
        catch (RuntimeException invalidName) { return; }
        // Logout must synchronously remove the ciphertext references before returning.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(name + ".iv").remove(name + ".data").commit();
    }
}
