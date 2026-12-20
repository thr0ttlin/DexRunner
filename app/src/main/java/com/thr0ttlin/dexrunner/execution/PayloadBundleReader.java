package com.thr0ttlin.dexrunner.execution;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads and extracts the active bundle for execution. Trust is checked by the main process. */
final class PayloadBundleReader {
    private static final String CONFIG_ENTRY = "config.json";
    private static final String SIGNATURE_ENTRY = "signature.bin";
    private static final String DEX_PREFIX = "payload_";
    private static final int MAX_CONFIG_BYTES = 1024 * 1024;
    private static final int MAX_DEX_BYTES = 64 * 1024 * 1024;
    private static final long MAX_TOTAL_DEX_BYTES = 64L * 1024L * 1024L;
    private static final Pattern DEX_NAME = Pattern.compile("classes(?:[2-9]|[1-9][0-9]+)?\\.dex");

    static final class LoadedPayload {
        final String name;
        final String entryClass;
        final String entryMethod;
        final List<File> dexFiles;

        LoadedPayload(String name, String entryClass, String entryMethod, List<File> dexFiles) {
            this.name = name;
            this.entryClass = entryClass;
            this.entryMethod = entryMethod;
            this.dexFiles = Collections.unmodifiableList(new ArrayList<>(dexFiles));
        }
    }

    private static final class DexFileInfo {
        final String name;
        final long size;
        DexFileInfo(String name, long size) { this.name = name; this.size = size; }
    }

    private PayloadBundleReader() {}

    static LoadedPayload loadAndExtract(Context context) throws Exception {
        // Same private active bundle maintained by the main-process BundleManager.
        File archive = new File(new File(context.getFilesDir(), "bundles"), "active.dexs");
        if (!archive.isFile()) throw new Exception("Active bundle not found: " + archive.getAbsolutePath());

        List<File> extracted = new ArrayList<>();
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry configEntry = zip.getEntry(CONFIG_ENTRY);
            if (configEntry == null || configEntry.isDirectory()) { throw new Exception("config.json not found in active bundle"); }

            byte[] configBytes;
            try (InputStream input = zip.getInputStream(configEntry)) { configBytes = readLimited(input, MAX_CONFIG_BYTES); }

            JSONObject config = new JSONObject(new String(configBytes, java.nio.charset.StandardCharsets.UTF_8));
            if (config.getInt("version") != 2) throw new Exception("Unsupported bundle format version");

            String name = requiredString(config, "namePOC");
            String entryFile = requiredString(config, "entryFile");
            String entryClass = requiredString(config, "entryPoint");
            String entryMethod = requiredString(config, "method");
            JSONArray fileArray = config.getJSONArray("files");
            int dexCount = config.getInt("dexCount");
            if (dexCount < 1 || dexCount > 64 || fileArray.length() != dexCount) { throw new Exception("Invalid DEX file list in active bundle"); }

            List<DexFileInfo> dexInfos = new ArrayList<>();
            Set<String> expectedEntries = new HashSet<>();
            expectedEntries.add(CONFIG_ENTRY);
            expectedEntries.add(SIGNATURE_ENTRY); // Allowed, but deliberately not inspected.
            Set<String> dexNames = new HashSet<>();
            boolean entryFileFound = false;
            for (int i = 0; i < fileArray.length(); i++) {
                JSONObject item = fileArray.getJSONObject(i);
                String fileName = requiredString(item, "file");
                long size = item.getLong("size");
                if (!DEX_NAME.matcher(fileName).matches() || !dexNames.add(fileName)) {
                    throw new Exception("Invalid or duplicate DEX filename: " + fileName);
                }
                if (size <= 0 || size > MAX_DEX_BYTES) throw new Exception("Invalid DEX size: " + fileName);
                dexInfos.add(new DexFileInfo(fileName, size));
                expectedEntries.add(fileName);
                if (entryFile.equals(fileName)) entryFileFound = true;
            }
            if (!entryFileFound) throw new Exception("Entry DEX is not listed in files[]");

            // Reject unexpected/duplicate ZIP records without interpreting signature metadata.
            Set<String> seen = new HashSet<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String entryName = entry.getName();
                if (entry.isDirectory() || !seen.add(entryName) || !expectedEntries.contains(entryName)) {
                    throw new Exception("Invalid ZIP entry in active bundle: " + entryName);
                }
            }
            if (!seen.contains(CONFIG_ENTRY)) throw new Exception("config.json not found in active bundle");
            for (DexFileInfo info : dexInfos) {
                if (!seen.contains(info.name)) throw new Exception("Missing DEX entry: " + info.name);
            }

            Collections.sort(dexInfos, Comparator.comparingInt(info -> dexOrdinal(info.name)));
            File codeCache = context.getCodeCacheDir();
            if (!codeCache.exists() && !codeCache.mkdirs()) throw new Exception("Unable to create code cache directory");
            deletePreviousPayloadDex(codeCache);

            long total = 0;
            for (DexFileInfo info : dexInfos) {
                ZipEntry zipEntry = zip.getEntry(info.name);
                File destination = new File(codeCache, DEX_PREFIX + info.name);
                File temporary = new File(codeCache, DEX_PREFIX + info.name + ".tmp");
                long copied = 0;
                try (InputStream input = zip.getInputStream(zipEntry);
                     FileOutputStream output = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[8192];
                    int length;
                    while ((length = input.read(buffer)) != -1) {
                        copied += length;
                        total += length;
                        if (copied > info.size || copied > MAX_DEX_BYTES || total > MAX_TOTAL_DEX_BYTES) {
                            throw new Exception("DEX entry exceeds its declared size: " + info.name);
                        }
                        output.write(buffer, 0, length);
                    }
                    output.getFD().sync();
                }
                if (copied != info.size) throw new Exception("DEX size mismatch: " + info.name);
                if (destination.exists() && !destination.delete()) throw new Exception("Unable to replace cached DEX: " + info.name);
                if (!temporary.renameTo(destination)) throw new Exception("Unable to cache DEX: " + info.name);
                //noinspection ResultOfMethodCallIgnored
                destination.setReadOnly();
                extracted.add(destination);
            }

            return new LoadedPayload(name, entryClass, entryMethod, extracted);
        } catch (Exception e) {
            for (File file : extracted) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            throw e;
        }
    }

    private static void deletePreviousPayloadDex(File directory) {
        File[] files = directory.listFiles();
        if (files == null) return;
        for (File file : files) {
            String name = file.getName();
            if (name.startsWith(DEX_PREFIX) && (name.endsWith(".dex") || name.endsWith(".dex.tmp"))) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    private static int dexOrdinal(String name) {
        if ("classes.dex".equals(name)) return 1;
        int start = "classes".length();
        int end = name.length() - ".dex".length();
        try { return Integer.parseInt(name.substring(start, end)); }
        catch (Exception ignored) { return Integer.MAX_VALUE; }
    }

    private static String requiredString(JSONObject object, String key) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) {
            throw new Exception("Missing or invalid '" + key + "'");
        }
        return (String) value;
    }

    private static byte[] readLimited(InputStream input, int limit) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int length;
        while ((length = input.read(buffer)) != -1) {
            if (output.size() + length > limit) throw new Exception("config.json exceeds size limit");
            output.write(buffer, 0, length);
        }
        return output.toByteArray();
    }
}
