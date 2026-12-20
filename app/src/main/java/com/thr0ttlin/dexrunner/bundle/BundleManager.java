package com.thr0ttlin.dexrunner.bundle;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.thr0ttlin.dexrunner.logging.LogStore;
import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.logging.LogTags;
import com.thr0ttlin.dexrunner.storage.UriFileUtils;

/**
 * Manages loading, verifying and caching a single .dexs bundle at a time.
 *
 * Bundle format (ZIP):
 *   config.json  – BundleMeta JSON including HMAC-SHA256 signature
 *   classes.dex
 *   classes2.dex … (optional multidex)
 */
public class BundleManager {
    public static final int BUNDLE_FORMAT_VERSION = 200;
    static final int MAX_CONFIG_BYTES = 1024 * 1024;
    static final int MAX_DEX_ENTRY_BYTES = 64 * 1024 * 1024;
    private static final long MAX_TOTAL_BUNDLE_BYTES = 64L * 1024L * 1024L;
    private static final String CONFIG_ENTRY = "config.json";
    private static final String SIGNATURE_ENTRY = "signature.bin";
    private static final String TAG = LogTags.APP;
    private static final String PREFIX = "bundle_";
    private static final Pattern DEX_NAME = Pattern.compile("classes(?:[2-9]|[1-9][0-9]+)?\\.dex");

    public enum TrustStatus { TRUSTED, PENDING_TRUST, PENDING_UNSIGNED, UNSIGNED_ALLOWED }

    public static final class BundleInfo {
        public final BundleMeta meta;
        public final List<File> dexFiles;
        public final TrustStatus trustStatus;
        /** Retained for UI/source compatibility; true only for a verified signed bundle. */
        public final boolean signatureOk;

        BundleInfo(BundleMeta meta, List<File> dexFiles, TrustStatus trustStatus) {
            this.meta = meta;
            this.dexFiles = Collections.unmodifiableList(new ArrayList<>(dexFiles));
            this.trustStatus = trustStatus;
            this.signatureOk = trustStatus == TrustStatus.TRUSTED;
        }
        public boolean isRunnable() {
            return trustStatus == TrustStatus.TRUSTED || trustStatus == TrustStatus.UNSIGNED_ALLOWED;
        }
        // BundleInfo withMeta(BundleMeta replacement) { return new BundleInfo(replacement, dexFiles, trustStatus); }
    }

    public static final class TrustedSignerInfo {
        public final String signerId;
        public final String signerName;
        public final long addedAt;

        TrustedSignerInfo(String signerId, String signerName, long addedAt) {
            this.signerId = signerId;
            this.signerName = signerName;
            this.addedAt = addedAt;
        }
    }

    private static final class ParsedBundle {
        final BundleMeta meta;
        final byte[] configBytes;
        final byte[] signature;
        final Map<String, byte[]> dexData;

        ParsedBundle(BundleMeta meta, byte[] configBytes, byte[] signature, Map<String, byte[]> dexData) {
            this.meta = meta;
            this.configBytes = configBytes;
            this.signature = signature;
            this.dexData = dexData;
        }
    }

    private final Context ctx;
    private final TrustedSignerStore signerStore;
    private volatile BundleInfo current;
    private File pendingBundleFile;

    public BundleManager(Context context) {
        this.ctx = context.getApplicationContext();
        this.signerStore = new TrustedSignerStore(this.ctx);
    }

    public synchronized BundleInfo getCurrentBundle() {
        return current;
    }

    public synchronized boolean hasPendingTrustDecision() {
        return current != null && (current.trustStatus == TrustStatus.PENDING_TRUST || current.trustStatus == TrustStatus.PENDING_UNSIGNED);
    }

    public synchronized List<TrustedSignerInfo> getTrustedSigners() {
        List<TrustedSignerStore.SignerRecord> records = signerStore.list();
        List<TrustedSignerInfo> result = new ArrayList<>();
        for (TrustedSignerStore.SignerRecord record : records) {
            String name = record.signerName == null || record.signerName.trim().isEmpty()
                    ? "Unnamed signer" : record.signerName;
            result.add(new TrustedSignerInfo(record.signerId, name, record.addedAt));
        }
        Collections.sort(result, (left, right) -> Long.compare(right.addedAt, left.addedAt));
        return result;
    }

    public synchronized void removeTrustedSigner(String signerId) {
        if (((DexRunnerApp) ctx).isExecutionActive()) {
            throw new IllegalStateException("Stop the running payload before removing a trusted signer");
        }
        signerStore.remove(signerId);

        if (current != null && current.meta.signed && signerId.equals(current.meta.signerId)) {
            current = new BundleInfo(current.meta, Collections.emptyList(), TrustStatus.PENDING_TRUST);
            pendingBundleFile = getPersistentBundleFile();
        }
        LogStore.get().w(TAG, "Trusted signer removed: " + signerId);
    }


    /** The app-specific external files directory where DEXLab pushes bundles through ADB. */
    public static File getInboxDir(Context context) {
        File external = context.getExternalFilesDir(null);
        File directory = external != null ? external : context.getFilesDir();
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            LogStore.get().e(TAG, "Unable to create bundle inbox directory: " + directory.getAbsolutePath());
        }
        return directory;

    }

    public synchronized void restoreLastBundle() throws Exception {
        File bundle = getPersistentBundleFile();
        if (!bundle.exists()) return;
        loadBundleFromFile(bundle);
        LogStore.get().i(TAG, "Restored previous bundle");
        LogStore.get().d(TAG, "Previous bundle path: " + bundle.getAbsolutePath());
    }

    public void loadBundle(Uri uri) throws Exception {
        File temporary = new File(ctx.getCacheDir(), "incoming.dexs");
        UriFileUtils.copyUriToFile(ctx, uri, temporary);
        try {
            loadBundleFromFile(temporary);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
        }
    }

    /** Load a bundle from an on-device file. No signature is accepted over ADB. */
    public synchronized void loadBundleFromFile(File source) throws Exception {
        if (((DexRunnerApp) ctx).isExecutionActive()) {
            throw new IllegalStateException("Stop the running payload before loading another bundle");
        }
        File resolved = resolveFile(source);
        if (!resolved.exists() || !resolved.isFile()) {
            throw new Exception("Bundle not found: " + resolved.getAbsolutePath()
                    + "\nPush bundles to: " + getInboxDir(ctx).getAbsolutePath());
        }
        if (resolved.length() > MAX_TOTAL_BUNDLE_BYTES) {
            throw new Exception("Bundle is too large");
        }

        File persisted = persistBundleFile(resolved);
        clearExtractedDexFiles();
        current = null;
        pendingBundleFile = persisted;

        // Load from a content URI (manual file picker)
        try {
            ParsedBundle parsed = parseBundle(persisted);
            if (parsed.meta.signed) {
                byte[] trustedKey = signerStore.get(parsed.meta.signerId);
                if (trustedKey == null) {
                    current = new BundleInfo(parsed.meta, Collections.emptyList(), TrustStatus.PENDING_TRUST);
                    LogStore.get().d(TAG, "Bundle requires signer verification: " + parsed.meta.signerId);
                    return;
                }
                try {
                    if (!BundleSigner.verifyHmac(trustedKey, parsed.configBytes, parsed.signature)) {
                        current = new BundleInfo(parsed.meta, Collections.emptyList(), TrustStatus.PENDING_TRUST);
                        LogStore.get().w(TAG, "Stored signer key did not verify this bundle; password confirmation required");
                        return;
                    }
                    verifyDexContents(parsed);
                    signerStore.updateNameIfMissing(parsed.meta.signerId, parsed.meta.signerName);
                    current = activateBundle(parsed, TrustStatus.TRUSTED);
                } finally {
                    java.util.Arrays.fill(trustedKey, (byte) 0);
                }
                LogStore.get().d(TAG, "Trusted bundle loaded: " + parsed.meta.namePOC);
                return;
            }

            current = new BundleInfo(parsed.meta, Collections.emptyList(), TrustStatus.PENDING_UNSIGNED);
            LogStore.get().w(TAG, "Unsigned bundle requires explicit approval: " + parsed.meta.namePOC);
        } catch (Exception e) {
            current = null; pendingBundleFile = null;
            clearExtractedDexFiles();
            //noinspection ResultOfMethodCallIgnored
            persisted.delete();
            throw e;
        }
    }

    /** Called from the UI after the user enters the DEXLab signing password. */
    public synchronized BundleInfo acceptPendingSigner(char[] password) throws Exception {
        if (current == null || current.trustStatus != TrustStatus.PENDING_TRUST || pendingBundleFile == null) {
            throw new IllegalStateException("There is no bundle waiting for signer verification");
        }

        byte[] key = null;
        try {
            ParsedBundle parsed = parseBundle(pendingBundleFile);
            if (!parsed.meta.signed) throw new IllegalStateException("Pending bundle is not signed");

            byte[] salt = Base64.decode(parsed.meta.signerSalt, Base64.NO_WRAP);
            key = BundleSigner.deriveKey(password, salt, parsed.meta.iterations);
            verifySignedBundle(parsed, key);

            // Persist only after the HMAC and all DEX hashes have passed.
            signerStore.put(parsed.meta.signerId, key, parsed.meta.signerName);
            current = activateBundle(parsed, TrustStatus.TRUSTED);
            LogStore.get().d(TAG, "Signer trusted: " + parsed.meta.signerId);
            return current;
        } finally {
            if (password != null) java.util.Arrays.fill(password, '\0');
            if (key != null) java.util.Arrays.fill(key, (byte) 0);
        }
    }

    /** Explicitly allows this one unsigned bundle; unsigned publishers are never remembered. */
    public synchronized BundleInfo allowPendingUnsignedBundle() throws Exception {
        if (current == null || current.trustStatus != TrustStatus.PENDING_UNSIGNED || pendingBundleFile == null) {
            throw new IllegalStateException("There is no unsigned bundle waiting for approval");
        }
        ParsedBundle parsed = parseBundle(pendingBundleFile);
        if (parsed.meta.signed) throw new IllegalStateException("Bundle is signed");
        verifyDexContents(parsed);
        current = activateBundle(parsed, TrustStatus.UNSIGNED_ALLOWED);
        LogStore.get().w(TAG, "User explicitly allowed unsigned bundle: " + parsed.meta.namePOC);
        return current;
    }

    public synchronized void clearBundleFiles() {
        if (((DexRunnerApp) ctx).isExecutionActive()) {
            throw new IllegalStateException("Stop the running payload before clearing the bundle");
        }
        clearExtractedDexFiles();
        current = null; pendingBundleFile = null;
        File active = getPersistentBundleFile();
        //noinspection ResultOfMethodCallIgnored
        active.delete();
    }

    private ParsedBundle parseBundle(File file) throws Exception {
        byte[] configBytes = null;
        byte[] signature = null;
        Map<String, byte[]> entries = new HashMap<>();
        Set<String> seen = new HashSet<>();
        long totalBytes = 0;

        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(file))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || name == null || name.isEmpty()
                        || name.startsWith("/") || name.contains("\\") || name.contains("../")
                        || name.equals("..")) {
                    throw new Exception("Invalid ZIP entry: " + name);
                }
                if (!seen.add(name)) throw new Exception("Duplicate ZIP entry: " + name);
                if (seen.size() > 66) throw new Exception("Too many ZIP entries");

                int maxSize;
                if (CONFIG_ENTRY.equals(name)) maxSize = MAX_CONFIG_BYTES;
                else if (SIGNATURE_ENTRY.equals(name)) maxSize = 64;
                else if (DEX_NAME.matcher(name).matches()) maxSize = MAX_DEX_ENTRY_BYTES;
                else throw new Exception("Unexpected ZIP entry: " + name);

                byte[] data = readZipEntry(zip, maxSize);
                totalBytes += data.length;
                if (totalBytes > MAX_TOTAL_BUNDLE_BYTES) throw new Exception("Bundle expands beyond size limit");

                if (CONFIG_ENTRY.equals(name)) configBytes = data;
                else if (SIGNATURE_ENTRY.equals(name)) signature = data;
                else entries.put(name, data);
                zip.closeEntry();
            }
        }

        if (configBytes == null) throw new Exception("config.json not found in bundle");
        BundleMeta meta;
        try {
            meta = BundleMeta.fromJson(new JSONObject(new String(configBytes, StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new Exception("config.json parse error: " + e.getMessage(), e);
        }

        if (meta.signed && (signature == null || signature.length != BundleSigner.KEY_LENGTH_BYTES)) {
            throw new Exception("Signed bundle must contain a 32-byte signature.bin");
        }
        if (!meta.signed && signature != null) {
            throw new Exception("Unsigned bundle must not contain signature.bin");
        }

        if (meta.signed) {
            byte[] salt;
            try {
                salt = Base64.decode(meta.signerSalt, Base64.NO_WRAP);
            } catch (IllegalArgumentException e) {
                throw new Exception("Invalid signer salt encoding", e);
            }
            if (salt.length < BundleSigner.MIN_SALT_BYTES || salt.length > BundleSigner.MAX_SALT_BYTES) {
                throw new Exception("Invalid signer salt length");
            }
            String expectedId = BundleSigner.signerId(salt);
            if (!expectedId.equals(meta.signerId)) throw new Exception("Signer ID does not match signer salt");
        }

        // ── extract DEX files ─────────────────────────────────────────────

        Set<String> describedFiles = new HashSet<>();
        for (BundleMeta.DexDescriptor descriptor : meta.dexFiles) describedFiles.add(descriptor.file);
        if (!describedFiles.equals(entries.keySet())) {
            throw new Exception("DEX entries do not match config.json files[]");
        }

        return new ParsedBundle(meta, configBytes, signature, entries);
    }

    private void verifySignedBundle(ParsedBundle parsed, byte[] key) throws Exception {
        if (!BundleSigner.verifyHmac(key, parsed.configBytes, parsed.signature)) {
            throw new SecurityException("Incorrect signing password or invalid bundle signature");
        }
        verifyDexContents(parsed);
    }

    private void verifyDexContents(ParsedBundle parsed) throws Exception {
        for (BundleMeta.DexDescriptor descriptor : parsed.meta.dexFiles) {
            byte[] data = parsed.dexData.get(descriptor.file);
            if (data == null) throw new SecurityException("Missing DEX file: " + descriptor.file);
            if (data.length != descriptor.size) {
                throw new SecurityException("DEX size mismatch: " + descriptor.file);
            }
            String actualHash = BundleSigner.sha256Hex(data);
            if (!actualHash.equals(descriptor.sha256)) {
                throw new SecurityException("DEX SHA-256 mismatch: " + descriptor.file);
            }
        }
    }

    private BundleInfo activateBundle(ParsedBundle parsed, TrustStatus status) throws Exception {
        // The main process verifies the archive and stores the approved active.dexs.
        // DEX extraction is performed only by PayloadExecutionService in :payload.
        BundleInfo info = new BundleInfo(parsed.meta, Collections.emptyList(), status);
        LogStore.get().i(TAG, "Bundle verified: " + parsed.meta.namePOC
                + " | dexes=" + parsed.meta.dexCount + " | trust=" + status);
        return info;
    }

    // ── bundle secret ─────────────────────────────────────────────────────
    private static int dexOrdinal(String name) {
        if ("classes.dex".equals(name)) return 1;
        int start = "classes".length();
        int end = name.length() - ".dex".length();
        try {
            return Integer.parseInt(name.substring(start, end));
        } catch (Exception ignored) {
            return Integer.MAX_VALUE;
        }
    }
    private void clearExtractedDexFiles() {
        File[] files = ctx.getCodeCacheDir().listFiles();
        if (files == null) return;
        for (File file : files) {
            String name = file.getName();
            if (name.startsWith(PREFIX) || name.startsWith("payload_")) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    private File getPersistentBundleFile() {
        return getPersistentBundleFile(ctx);
    }

    public static File getPersistentBundleFile(Context context) {
        File directory = new File(context.getFilesDir(), "bundles");
        if (!directory.exists()) {
            //noinspection ResultOfMethodCallIgnored
            directory.mkdirs();
        }
        return new File(directory, "active.dexs");
    }

    // ── housekeeping ──────────────────────────────────────────────────────
    private File persistBundleFile(File source) throws Exception {
        File destination = getPersistentBundleFile();
        if (source.getCanonicalPath().equals(destination.getCanonicalPath())) return source;

        File temporary = new File(destination.getParentFile(), "active.dexs.tmp");
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(temporary)) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = input.read(buffer)) != -1) output.write(buffer, 0, length);
            output.getFD().sync();
        }
//        current = null;
        if (destination.exists() && !destination.delete()) throw new Exception("Unable to replace previous bundle");
        if (!temporary.renameTo(destination)) throw new Exception("Unable to persist bundle");
        return destination;
    }

    /**
     * If the given file does not exist, check whether a file with the same name
     * exists in the inbox directory. This handles the /sdcard/ vs
     * /storage/emulated/0/ symlink discrepancy on Android.
     */
    private File resolveFile(File file) {
        if (file.exists()) return file;
        File candidate = new File(getInboxDir(ctx), file.getName());
        if (candidate.exists()) return candidate;
        try {
            File canonical = file.getCanonicalFile();
            if (canonical.exists()) return canonical;
        } catch (Exception ignored) {}
        return file; // return original; caller will throw a clear error
    }

    /** Must produce the same JSON string as the VS Code extension's buildSignaturePayload(). */
    private static byte[] readZipEntry(ZipInputStream input, int maxBytes) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int length;
        while ((length = input.read(buffer)) != -1) {
            if (length == 0) continue;
            if (output.size() + length > maxBytes) throw new Exception("ZIP entry exceeds size limit");
            output.write(buffer, 0, length);
        }
        return output.toByteArray();
    }
}
