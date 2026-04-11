package com.thr0ttlin.dexrunner;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Manages loading, verifying and caching a single .dexs bundle at a time.
 *
 * Bundle format (ZIP):
 *   config.json  – BundleMeta JSON including HMAC-SHA256 signature
 *   classes.dex
 *   classes2.dex … (optional multidex)
 */
public class BundleManager {

    public static class BundleInfo {
        public final BundleMeta meta;
        public final List<File> dexFiles;   // extracted to code-cache dir
        public final boolean    signatureOk;

        BundleInfo(BundleMeta meta, List<File> dexFiles, boolean signatureOk) {
            this.meta        = meta;
            this.dexFiles    = Collections.unmodifiableList(dexFiles);
            this.signatureOk = signatureOk;
        }
    }

    private static final String TAG    = MainActivity.TAG;
    private static final String PREFIX = "bundle_";

    private final Context ctx;
    private BundleInfo current;

    // Shared prefs key for the bundle secret
    private static final String PREFS  = "dexrunner_prefs";
    private static final String PREF_SECRET = "bundle_secret";

    public BundleManager(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    // ── public API ────────────────────────────────────────────────────────

    public BundleInfo getCurrentBundle() { return current; }

    /** Load from a content URI (manual file picker). */
    public void loadBundle(Uri uri, String expectedSignature) throws Exception {
        File tmp = new File(ctx.getCacheDir(), "incoming.dexs");
        Utils.copyUriToFile(ctx, uri, tmp);
        loadBundleFromFile(tmp, expectedSignature);
        tmp.delete();
    }

    /** Load from an on-device file path (adb push via broadcast). */
    public void loadBundleFromFile(File file, String expectedSignature) throws Exception {
        if (!file.exists()) throw new Exception("Bundle file not found: " + file.getAbsolutePath());

        // Clear previous bundle files
        clearBundleFiles();

        List<byte[]> dexDataList  = new ArrayList<>();
        List<String> dexNameList  = new ArrayList<>();
        BundleMeta   meta         = null;
        String       rawConfigJson = null;

        // --- parse ZIP ---
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(file))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();

                if (name.equals("config.json")) {
                    byte[] data = readZipEntry(zis);
                    rawConfigJson = new String(data, StandardCharsets.UTF_8);
                    try {
                        meta = BundleMeta.fromJson(new JSONObject(rawConfigJson));
                        Log.d(TAG, "Parsed config.json: " + meta);
                    } catch (Exception e) {
                        throw new Exception("config.json parse error: " + e.getMessage());
                    }

                } else if (name.endsWith(".dex")) {
                    dexDataList.add(readZipEntry(zis));
                    dexNameList.add(name);
                    Log.d(TAG, "Found DEX entry: " + name);
                }

                zis.closeEntry();
            }
        }

        if (meta == null)  throw new Exception("config.json not found in bundle");
        if (dexDataList.isEmpty()) throw new Exception("No .dex files found in bundle");

        // --- verify HMAC signature ---
        boolean sigOk = false;
        String storedSecret = getStoredSecret();

        if (storedSecret != null && !storedSecret.isEmpty() && !meta.signature.isEmpty()) {
            try {
                String computed = hmacSha256(buildSignaturePayload(meta), storedSecret);
                sigOk = computed.equalsIgnoreCase(meta.signature);
                Log.d(TAG, "Signature check: expected=" + meta.signature
                        + " computed=" + computed + " ok=" + sigOk);
            } catch (Exception e) {
                Log.e(TAG, "Signature verification failed", e);
            }
        } else {
            // No secret configured — treat as unverified but load anyway
            Log.w(TAG, "No bundle secret configured, skipping signature check");
            sigOk = true;
        }

        // If a specific signature was passed from the broadcast (as extra sanity check)
        if (expectedSignature != null && !expectedSignature.isEmpty()) {
            if (!expectedSignature.equalsIgnoreCase(meta.signature)) {
                Log.w(TAG, "Broadcast signature mismatch, loading anyway");
            }
        }

        // --- extract DEX files to code-cache ---
        File codeCache = ctx.getCodeCacheDir();
        if (!codeCache.exists()) codeCache.mkdirs();

        List<File> dexFiles = new ArrayList<>();
        // Sort by name so classes.dex is always first (primary)
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < dexNameList.size(); i++) order.add(i);
        order.sort((a, b) -> dexNameList.get(a).compareTo(dexNameList.get(b)));

        for (int idx : order) {
            File dest = new File(codeCache, PREFIX + dexNameList.get(idx));
            try (FileOutputStream fos = new FileOutputStream(dest)) {
                fos.write(dexDataList.get(idx));
            }
            dest.setReadOnly();
            dexFiles.add(dest);
            Log.d(TAG, "Extracted: " + dest.getAbsolutePath()
                    + " (" + dexDataList.get(idx).length + " bytes)");
        }

        current = new BundleInfo(meta, dexFiles, sigOk);
        Log.i(TAG, "Bundle ready: " + meta.namePOC
                + " | dexes=" + dexFiles.size()
                + " | sigOk=" + sigOk);
    }

    // ── bundle secret ─────────────────────────────────────────────────────

    /** Store the HMAC secret received from DEXLab extension (or manually). */
    public void storeSecret(String secret) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(PREF_SECRET, secret).apply();
    }

    private String getStoredSecret() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(PREF_SECRET, "");
    }

    // ── housekeeping ──────────────────────────────────────────────────────

    public void clearBundleFiles() {
        File[] files = ctx.getCodeCacheDir().listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().startsWith(PREFIX)) {
                if (f.delete()) Log.d(TAG, "Deleted old: " + f.getName());
            }
        }
        current = null;
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private static byte[] readZipEntry(ZipInputStream zis) throws Exception {
        byte[] buf    = new byte[8192];
        int    r;
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        while ((r = zis.read(buf)) > 0) baos.write(buf, 0, r);
        return baos.toByteArray();
    }

    /**
     * Rebuild the canonical JSON that was signed by the VS Code extension.
     * Keys are sorted alphabetically (mirrors JSON.stringify on sorted keys).
     */
    private static String buildSignaturePayload(BundleMeta m) throws Exception {
        // Must match the order produced by Object.keys(meta).sort() in extension.ts
        JSONObject o = new JSONObject();
        o.put("classes",    m.classes);
        o.put("date",       m.date);
        o.put("dexes",      m.dexes);
        o.put("entryFile",  m.entryFile);
        o.put("entryPoint", m.entryPoint);
        o.put("method",     m.method);
        o.put("namePOC",    m.namePOC);
        o.put("version",    m.version);
        // Note: "signature" field is excluded (it was added after signing)

        // JSONObject does not preserve insertion order in older APIs.
        // Build a sorted JSON manually to guarantee stable ordering.
        String[] keys = {"classes","date","dexes","entryFile","entryPoint","method","namePOC","version"};
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < keys.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(keys[i]).append('"').append(':');
            Object v = o.get(keys[i]);
            if (v instanceof String) {
                sb.append('"').append(((String) v)
                        .replace("\\", "\\\\")
                        .replace("\"", "\\\"")).append('"');
            } else {
                sb.append(v);
            }
        }
        sb.append('}');
        return sb.toString();
    }

    private static String hmacSha256(String data, String secret)
            throws NoSuchAlgorithmException, InvalidKeyException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(64);
        for (byte b : raw) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}