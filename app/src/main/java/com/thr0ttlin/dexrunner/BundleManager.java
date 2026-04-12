package com.thr0ttlin.dexrunner;

import android.content.Context;
import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.thr0ttlin.dexrunner.logger.LogStore;

/**
 * Manages loading, verifying and caching a single .dexs bundle at a time.
 *
 * Bundle format (ZIP):
 *   config.json  – BundleMeta JSON including HMAC-SHA256 signature
 *   classes.dex
 *   classes2.dex … (optional multidex)
 */
public class BundleManager {
    public final int DEX_BUNDLE_VERSION = 100;

    public static class BundleInfo {
        public final BundleMeta meta;
        public final List<File> dexFiles;
        public final boolean    signatureOk;

        BundleInfo(BundleMeta meta, List<File> dexFiles, boolean signatureOk) {
            this.meta        = meta;
            this.dexFiles    = Collections.unmodifiableList(dexFiles);
            this.signatureOk = signatureOk;
        }
    }

    private static final String TAG    = MainActivity.TAG;
    private static final String PREFIX = "bundle_";

    static final String PREFS       = "dexrunner_prefs";
    static final String PREF_SECRET = "bundle_secret";

    /**
     * The directory where DEXLab adb-pushes .dexs bundles.
     * No storage permission needed — this is the app's own external dir.
     */
    public static File getInboxDir(Context ctx) {
        File dir = new File(ctx.getExternalFilesDir(null), "DEXLab");
        if (!dir.exists()) {
            boolean ok = dir.mkdirs();
            LogStore.get().d(TAG, "Inbox dir: " + dir.getAbsolutePath() + " created=" + ok);
        }
        return dir;
    }

    private final Context ctx;
    private BundleInfo current;

    public BundleManager(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    // ── public API ────────────────────────────────────────────────────────

    public BundleInfo getCurrentBundle() { return current; }

    /** Load from a content URI (manual file picker). */
    public void loadBundle(Uri uri, String expectedSignature) throws Exception {
        File tmp = new File(ctx.getCacheDir(), "incoming.dexs");
        Utils.copyUriToFile(ctx, uri, tmp);
        try {
            loadBundleFromFile(tmp, expectedSignature);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** Load from an on-device file (adb push via broadcast). */
    public void loadBundleFromFile(File file, String expectedSignature) throws Exception {
        // /sdcard/ is a symlink to /storage/emulated/0/ on most devices.
        // File.exists() does not resolve that symlink reliably when the path
        // comes from an adb broadcast extra, so we try a canonical fallback.
        file = resolveFile(file);

        if (!file.exists()) {
            throw new Exception(
                    "Bundle not found: " + file.getAbsolutePath() + "\n"
                            + "Push bundles to: " + getInboxDir(ctx).getAbsolutePath());
        }

        clearBundleFiles();

        List<byte[]> dexDataList = new ArrayList<>();
        List<String> dexNameList = new ArrayList<>();
        BundleMeta   meta        = null;

        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(file))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.equals("config.json")) {
                    byte[] data = readZipEntry(zis);
                    String json = new String(data, StandardCharsets.UTF_8);
                    try {
                        meta = BundleMeta.fromJson(new JSONObject(json));
                        LogStore.get().d(TAG, "config.json: " + meta);
                    } catch (Exception e) {
                        throw new Exception("config.json parse error: " + e.getMessage());
                    }
                } else if (name.endsWith(".dex")) {
                    dexDataList.add(readZipEntry(zis));
                    dexNameList.add(name);
                    LogStore.get().d(TAG, "DEX entry: " + name);
                }
                zis.closeEntry();
            }
        }

        if (meta == null)                               throw new Exception("config.json not found in bundle");
        if (dexDataList.isEmpty())                      throw new Exception("No .dex files found in bundle");
        if (meta.version != this.DEX_BUNDLE_VERSION)    throw new Exception("Unsupported bundle version");

        // ── signature verification ────────────────────────────────────────
        boolean sigOk  = false;
        String  secret = getStoredSecret();

        if (secret != null && !secret.isEmpty() && !meta.signature.isEmpty()) {
            try {
                String computed = hmacSha256(buildSignaturePayload(meta), secret);
                sigOk = computed.equalsIgnoreCase(meta.signature);
                LogStore.get().d(TAG, "Signature ok=" + sigOk);
            } catch (Exception e) {
                LogStore.get().e(TAG, "Signature error", e);
            }
        } else {
            LogStore.get().w(TAG, "No bundle secret stored — signature check skipped");
            sigOk = true;
        }

        // ── extract DEX files ─────────────────────────────────────────────
        File codeCache = ctx.getCodeCacheDir();
        if (!codeCache.exists()) //noinspection ResultOfMethodCallIgnored
            codeCache.mkdirs();

        // Sort so classes.dex is always first (primary dex)
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < dexNameList.size(); i++) order.add(i);
        order.sort((a, b) -> dexNameList.get(a).compareTo(dexNameList.get(b)));

        List<File> dexFiles = new ArrayList<>();
        for (int idx : order) {
            File dest = new File(codeCache, PREFIX + dexNameList.get(idx));
            try (FileOutputStream fos = new FileOutputStream(dest)) {
                fos.write(dexDataList.get(idx));
            }
            //noinspection ResultOfMethodCallIgnored
            dest.setReadOnly();
            dexFiles.add(dest);
            LogStore.get().d(TAG, "Extracted: " + dest.getName() + " (" + dexDataList.get(idx).length + " B)");
        }

        current = new BundleInfo(meta, dexFiles, sigOk);
        LogStore.get().i(TAG, "Bundle ready: " + meta.namePOC
                + " | dexes=" + dexFiles.size() + " | sigOk=" + sigOk);
    }

    // ── bundle secret ─────────────────────────────────────────────────────

    public void storeSecret(String secret) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(PREF_SECRET, secret).apply();
        LogStore.get().i(TAG, "Bundle secret stored");
    }

    private String getStoredSecret() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(PREF_SECRET, "");
    }

    // ── housekeeping ──────────────────────────────────────────────────────

    public void clearBundleFiles() {
        File[] files = ctx.getCodeCacheDir().listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().startsWith(PREFIX) && f.delete()) {
                    LogStore.get().d(TAG, "Deleted: " + f.getName());
                }
            }
        }
        current = null;
    }

    // ── private helpers ───────────────────────────────────────────────────

    /**
     * If the given file does not exist, check whether a file with the same name
     * exists in the inbox directory. This handles the /sdcard/ vs
     * /storage/emulated/0/ symlink discrepancy on Android.
     */
    private File resolveFile(File file) {
        if (file.exists()) return file;
        // Try the canonical inbox dir with the same filename
        File inboxCandidate = new File(getInboxDir(ctx), file.getName());
        if (inboxCandidate.exists()) {
            LogStore.get().d(TAG, "Resolved " + file.getAbsolutePath()
                    + " -> " + inboxCandidate.getAbsolutePath());
            return inboxCandidate;
        }
        // Try to canonicalize the original path (resolves symlinks on the FS level)
        try {
            File canonical = file.getCanonicalFile();
            if (canonical.exists()) {
                LogStore.get().d(TAG, "Canonicalized " + file.getAbsolutePath()
                        + " -> " + canonical.getAbsolutePath());
                return canonical;
            }
        } catch (Exception ignored) {}
        return file; // return original; caller will throw a clear error
    }

    private static byte[] readZipEntry(ZipInputStream zis) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = zis.read(buf)) > 0) baos.write(buf, 0, r);
        return baos.toByteArray();
    }

    /** Must produce the same JSON string as the VS Code extension's buildSignaturePayload(). */
    private static String buildSignaturePayload(BundleMeta m) {
        // Keys sorted alphabetically — mirrors Object.keys(meta).sort() in extension.ts
        String[] keys = {"authorPOC", "classes","date","dexes","entryFile","entryPoint", "method", "namePOC","version"};
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < keys.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(keys[i]).append('"').append(':');
            switch (keys[i]) {
                case "classes":    sb.append(m.classes);                       break;
                case "date":       appendStr(sb, m.date);                      break;
                case "dexes":      sb.append(m.dexes);                         break;
                case "entryFile":  appendStr(sb, m.entryFile);                 break;
                case "entryPoint": appendStr(sb, m.entryPoint);                break;
                case "method":     appendStr(sb, m.method);                    break;
                case "authorPOC":  appendStr(sb, m.authorPOC);                 break;
                case "namePOC":    appendStr(sb, m.namePOC);                   break;
                case "version":    sb.append(m.version);                       break;
            }
        }
        return sb.append('}').toString();
    }

    private static void appendStr(StringBuilder sb, String s) {
        sb.append('"')
                .append(s.replace("\\", "\\\\").replace("\"", "\\\""))
                .append('"');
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