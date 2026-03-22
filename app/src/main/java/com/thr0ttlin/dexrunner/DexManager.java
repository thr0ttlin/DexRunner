package com.thr0ttlin.dexrunner;

import android.content.Context;
import android.net.Uri;

import dalvik.system.DexClassLoader;
import dalvik.system.DexFile;

import java.io.File;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

public class DexManager {
    public static class DexEntry {
        public final File file;
        public final String displayName;
        public final int classCount;

        public DexEntry(File file, String displayName, int classCount) {
            this.file = file;
            this.displayName = displayName;
            this.classCount = classCount;
        }
    }

    private final Context ctx;
    private final List<DexEntry> entries = new ArrayList<>();

    public DexManager(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public List<DexEntry> getEntries() {
        return entries;
    }

    public DexEntry addDexFromUri(Uri uri, String displayName) throws Exception {
        File codeCache = ctx.getCodeCacheDir();
        if (!codeCache.exists()) codeCache.mkdirs();

        File dest = new File(codeCache, "payload_" + System.currentTimeMillis() + ".dex");

        Utils.copyUriToFile(ctx, uri, dest);

        if (!dest.setReadOnly()) {
            dest.setWritable(false);
            dest.setReadable(true);
        }

        int count = 0;
        try {
            DexFile d = new DexFile(dest.getAbsolutePath());
            Enumeration<String> e = d.entries();
            while (e.hasMoreElements()) {
                e.nextElement();
                count++;
            }
            d.close();
        } catch (Throwable ignored) {
        }

        DexEntry entry = new DexEntry(dest, displayName != null ? displayName : dest.getName(), count);
        entries.add(entry);
        return entry;
    }

    public DexClassLoader buildUnifiedLoader() {
        if (entries.isEmpty()) {
            throw new IllegalStateException("No DEX files loaded");
        }

        StringBuilder path = new StringBuilder();

        for (DexEntry f : entries) {
            if (path.length() > 0) path.append(":");
            path.append(f.file.getAbsolutePath());
        }

        File optDir = ctx.getCodeCacheDir();
        return new DexClassLoader(
                path.toString(),
                optDir.getAbsolutePath(),
                null,
                ctx.getClassLoader()
        );
    }

    public void clearAll() {
        File codeCache = ctx.getCodeCacheDir();
        File[] files = codeCache.listFiles();
        if (files == null) return;

        for (File f : files) {
            if (f.getName().startsWith("payload_")) {
                f.delete();
            }
        }
        entries.clear();
    }
}