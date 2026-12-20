package com.thr0ttlin.dexrunner.bundle;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Stores verified signer keys encrypted with a non-exportable Android Keystore key. */
final class TrustedSignerStore {
    private static final String PREFS = "trusted_signers_v2";
    private static final String MASTER_KEY_ALIAS = "dexrunner.trusted-signers.v2";
    private static final String KEY_PREFIX = "signer_";
    private static final String NAME_PREFIX = "name_";
    private static final String ADDED_PREFIX = "added_";
    private static final String ANDROID_KEY_STORE = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private final Context context;

    static final class SignerRecord {
        final String signerId;
        final String signerName;
        final long addedAt;

        SignerRecord(String signerId, String signerName, long addedAt) {
            this.signerId = signerId;
            this.signerName = signerName;
            this.addedAt = addedAt;
        }
    }

    TrustedSignerStore(Context context) { this.context = context.getApplicationContext(); }

    synchronized byte[] get(String signerId) throws Exception {
        validateSignerId(signerId);
        String stored = preferences().getString(prefKey(signerId), null);
        if (stored == null) return null;

        byte[] packed;
        try { packed = Base64.decode(stored, Base64.NO_WRAP); }
        catch (IllegalArgumentException e) { remove(signerId); return null; }
        if (packed.length <= 12 + 16) { remove(signerId); return null; }

        byte[] iv = Arrays.copyOfRange(packed, 0, 12);
        byte[] ciphertext = Arrays.copyOfRange(packed, 12, packed.length);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(signerId.getBytes(StandardCharsets.UTF_8));
            byte[] key = cipher.doFinal(ciphertext);
            if (key.length != BundleSigner.KEY_LENGTH_BYTES) {
                Arrays.fill(key, (byte) 0);
                remove(signerId);
                return null;
            }
            return key;
        } catch (Exception e) {
            // Corrupt or invalidated stored key: force the normal first-trust flow again.
            remove(signerId);
            return null;
        } finally {
            Arrays.fill(packed, (byte) 0);
            Arrays.fill(ciphertext, (byte) 0);
        }
    }

    synchronized void put(String signerId, byte[] derivedKey, String signerName) throws Exception {
        validateSignerId(signerId);
        if (derivedKey == null || derivedKey.length != BundleSigner.KEY_LENGTH_BYTES) {
            throw new IllegalArgumentException("Invalid signer key");
        }

        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey());
        cipher.updateAAD(signerId.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(derivedKey);
        byte[] packed = new byte[iv.length + ciphertext.length];
        System.arraycopy(iv, 0, packed, 0, iv.length);
        System.arraycopy(ciphertext, 0, packed, iv.length, ciphertext.length);

        String suffix = prefSuffix(signerId);
        SharedPreferences prefs = preferences();
        long addedAt = prefs.getLong(addedKey(suffix), 0L);
        if (addedAt <= 0L) addedAt = System.currentTimeMillis();
        String safeName = signerName == null ? "" : signerName.trim();
        if (safeName.length() > 80) safeName = safeName.substring(0, 80);

        boolean saved = prefs.edit()
                .putString(prefKey(signerId), Base64.encodeToString(packed, Base64.NO_WRAP))
                .putString(nameKey(suffix), safeName)
                .putLong(addedKey(suffix), addedAt)
                .commit();

        Arrays.fill(ciphertext, (byte) 0);
        Arrays.fill(packed, (byte) 0);
        if (!saved) throw new IllegalStateException("Unable to persist trusted signer");
    }

    synchronized void updateNameIfMissing(String signerId, String signerName) {
        validateSignerId(signerId);
        if (signerName == null || signerName.trim().isEmpty()) return;

        String suffix = prefSuffix(signerId);
        SharedPreferences prefs = preferences();
        if (!prefs.contains(prefKey(signerId))) return;
        String currentName = prefs.getString(nameKey(suffix), "");
        if (currentName != null && !currentName.trim().isEmpty()) return;

        String safeName = signerName.trim();
        if (safeName.length() > 80) safeName = safeName.substring(0, 80);
        prefs.edit().putString(nameKey(suffix), safeName).commit();
    }

    synchronized List<SignerRecord> list() {
        SharedPreferences prefs = preferences();
        Map<String, ?> all = prefs.getAll();
        List<SignerRecord> result = new ArrayList<>();
        for (String key : all.keySet()) {
            if (!key.startsWith(KEY_PREFIX)) continue;
            String suffix = key.substring(KEY_PREFIX.length());
            if (!suffix.matches("[0-9a-f]{64}")) continue;

            String signerId = "sha256:" + suffix;
            String name = prefs.getString(nameKey(suffix), "");
            long addedAt = prefs.getLong(addedKey(suffix), 0L);
            result.add(new SignerRecord(signerId, name, addedAt));
        }
        return result;
    }

    synchronized void remove(String signerId) {
        validateSignerId(signerId);
        String suffix = prefSuffix(signerId);
        boolean removed = preferences().edit()
                .remove(prefKey(signerId))
                .remove(nameKey(suffix))
                .remove(addedKey(suffix))
                .commit();
        if (!removed) throw new IllegalStateException("Unable to remove trusted signer");
    }

    private SecretKey getOrCreateMasterKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEY_STORE);
        keyStore.load(null);
        java.security.Key existing = keyStore.getKey(MASTER_KEY_ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(MASTER_KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private SharedPreferences preferences() { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    private static String prefKey(String signerId) { return KEY_PREFIX + prefSuffix(signerId); }
    private static String prefSuffix(String signerId) { return signerId.substring("sha256:".length()); }
    private static String nameKey(String suffix) { return NAME_PREFIX + suffix; }
    private static String addedKey(String suffix) { return ADDED_PREFIX + suffix; }

    private static void validateSignerId(String signerId) {
        if (signerId == null || !signerId.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid signer ID");
        }
    }
}
