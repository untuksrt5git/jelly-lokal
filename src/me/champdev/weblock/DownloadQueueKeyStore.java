package me.champdev.weblock;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.security.KeyStore;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Separate Android Keystore key for the download queue; never reuse the Jellyfin token key. */
final class DownloadQueueKeyStore {
    private static final String ALIAS = "JellyLokal.DownloadQueue.AESGCM.v1";

    private DownloadQueueKeyStore() { }

    static synchronized SecretKey getExisting() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) throw new java.security.KeyStoreException("Download queue key is missing");
        java.security.Key existing = store.getKey(ALIAS, null);
        if (!(existing instanceof SecretKey)) throw new IllegalStateException("Download queue key is unavailable");
        return (SecretKey) existing;
    }

    static synchronized SecretKey getOrCreate() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) {
            java.security.Key existing = store.getKey(ALIAS, null);
            if (!(existing instanceof SecretKey)) throw new IllegalStateException("Download queue key is unavailable");
            return (SecretKey) existing;
        }

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }
}
