package com.thr0ttlin.dexrunner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.thr0ttlin.dexrunner.LogStore;
import android.widget.Toast;

import java.io.File;

/**
 * Receives ADB broadcasts from the DEXLab VS Code extension.
 *
 * ── Actions ──────────────────────────────────────────────────────────────────
 *
 * LOAD_BUNDLE
 *   adb shell am broadcast \
 *     -a com.thr0ttlin.dexrunner.action.LOAD_BUNDLE \
 *     -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
 *     --es bundle_path /sdcard/Android/data/com.thr0ttlin.dexrunner/files/DEXLab/payload.dexs \
 *     --es signature <hmac-sha256-hex>
 *
 * RUN_BUNDLE
 *   --es bundle_path  (optional, uses last loaded bundle if absent)
 *   --es entry_class  (optional, overrides meta)
 *   --es entry_method (optional, overrides meta)
 *   --es signature    (optional)
 *
 * SET_SECRET  — provision HMAC secret from dexlab.config.json bundleSecret
 *   adb shell am broadcast \
 *     -a com.thr0ttlin.dexrunner.action.SET_SECRET \
 *     -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
 *     --es secret <bundleSecret>
 */
public class DEXLabReceiver extends BroadcastReceiver {

    private static final String TAG = MainActivity.TAG;

    static final String ACTION_LOAD       = "com.thr0ttlin.dexrunner.action.LOAD_BUNDLE";
    static final String ACTION_RUN        = "com.thr0ttlin.dexrunner.action.RUN_BUNDLE";
    static final String ACTION_SET_SECRET = "com.thr0ttlin.dexrunner.action.SET_SECRET";
    static final String ACTION_DIAG        = "com.thr0ttlin.dexrunner.action.DIAG";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        String action = intent.getAction();
        LogStore.get().d(TAG, "Broadcast: " + action);

        DexRunnerApp app     = (DexRunnerApp) context.getApplicationContext();
        boolean      verbose = app.isVerbose();

        switch (action) {
            case ACTION_LOAD:
                handleLoad(context, app, intent, verbose);
                break;
            case ACTION_RUN:
                handleRun(context, app, intent, verbose);
                break;
            case ACTION_SET_SECRET:
                handleSetSecret(context, app, intent);
                break;
            case ACTION_DIAG:
                handleDiag(context, app);
                break;
        }
    }

    // ── DIAG ──────────────────────────────────────────────────────────────

    private void handleDiag(Context context, DexRunnerApp app) {
        File inboxDir = BundleManager.getInboxDir(context);
        LogStore.get().i(TAG, "=== DIAG ===");
        LogStore.get().i(TAG, "inboxDir exists=" + inboxDir.exists() + " path=" + inboxDir.getAbsolutePath());
        File[] files = inboxDir.listFiles();
        if (files == null) {
            LogStore.get().i(TAG, "listFiles() returned null (no access or empty)");
        } else {
            LogStore.get().i(TAG, "listFiles() count=" + files.length);
            for (File f : files) LogStore.get().i(TAG, "  " + f.getName() + " size=" + f.length());
        }
        // Also check getExternalFilesDirs (all volumes)
        File[] extDirs = context.getExternalFilesDirs(null);
        for (File d : extDirs) {
            LogStore.get().i(TAG, "externalFilesDir: " + (d != null ? d.getAbsolutePath() : "null"));
        }
        LogStore.get().i(TAG, "=== END DIAG ===");
        toast(context, "Diag logged — check logcat DexRunner");
    }

    // ── SET_SECRET ────────────────────────────────────────────────────────

    private void handleSetSecret(Context context, DexRunnerApp app, Intent intent) {
        String secret = intent.getStringExtra("secret");
        if (secret == null || secret.isEmpty()) {
            LogStore.get().e(TAG, "SET_SECRET: 'secret' extra missing");
            toast(context, "DEXLab: secret extra missing");
            return;
        }
        app.getBundleManager().storeSecret(secret);
        LogStore.get().i(TAG, "SET_SECRET: secret stored (" + secret.length() + " chars)");
        toast(context, "DEXLab: bundle secret stored");
        app.notifyBundleChanged();
    }

    // ── LOAD_BUNDLE ───────────────────────────────────────────────────────

    private void handleLoad(Context context, DexRunnerApp app, Intent intent, boolean verbose) {
        String bundlePath = intent.getStringExtra("bundle_path");
        String signature  = intent.getStringExtra("signature");

        if (bundlePath == null || bundlePath.isEmpty()) {
            LogStore.get().e(TAG, "LOAD_BUNDLE: bundle_path extra missing");
            toast(context, "DEXLab: bundle_path missing");
            return;
        }

        if (verbose) LogStore.get().d(TAG, "LOAD_BUNDLE: " + bundlePath);

        File file = new File(bundlePath);
        try {
            app.getBundleManager().loadBundleFromFile(file, signature);
            String name = bundleName(app);
            LogStore.get().i(TAG, "Bundle loaded: " + name);
            toast(context, "Loaded: " + name);
            app.notifyBundleChanged();
        } catch (Exception e) {
            LogStore.get().e(TAG, "LOAD_BUNDLE failed", e);
            toast(context, "Load error: " + e.getMessage());
        }
    }

    // ── RUN_BUNDLE ────────────────────────────────────────────────────────

    private void handleRun(Context context, DexRunnerApp app, Intent intent, boolean verbose) {
        String bundlePath  = intent.getStringExtra("bundle_path");
        String entryClass  = intent.getStringExtra("entry_class");
        String entryMethod = intent.getStringExtra("entry_method");
        String signature   = intent.getStringExtra("signature");

        BundleManager bm = app.getBundleManager();

        // Optionally load a new bundle first
        if (bundlePath != null && !bundlePath.isEmpty()) {
            File file = new File(bundlePath);
            if (file.exists()) {
                try {
                    if (verbose) LogStore.get().d(TAG, "RUN_BUNDLE: loading " + bundlePath);
                    bm.loadBundleFromFile(file, signature);
                    String name = bundleName(app);
                    LogStore.get().i(TAG, "Bundle loaded for run: " + name);
                    app.notifyBundleChanged();
                } catch (Exception e) {
                    LogStore.get().e(TAG, "RUN_BUNDLE load failed", e);
                    toast(context, "Load error: " + e.getMessage());
                    return;
                }
            } else {
                LogStore.get().e(TAG, "RUN_BUNDLE: file not found: " + bundlePath);
                toast(context, "File not found: " + new File(bundlePath).getName());
                return;
            }
        }

        BundleManager.BundleInfo bundle = bm.getCurrentBundle();
        if (bundle == null) {
            LogStore.get().e(TAG, "RUN_BUNDLE: no bundle loaded");
            toast(context, "DEXLab: no bundle loaded");
            return;
        }

        final BundleManager.BundleInfo effective;
        if ((entryClass  != null && !entryClass.isEmpty()) ||
                (entryMethod != null && !entryMethod.isEmpty())) {
            effective = withOverride(bundle, entryClass, entryMethod);
        } else {
            effective = bundle;
        }

        String pocName = effective.meta.namePOC;
        if (verbose) LogStore.get().d(TAG, "RUN_BUNDLE: " + pocName
                + " class=" + effective.meta.entryPoint
                + " method=" + effective.meta.method);

        try {
            PayloadExecutor.execute(context, effective, verbose);
            LogStore.get().i(TAG, "Payload executed: " + pocName);
            toast(context, "Payload \"" + pocName + "\" executed");
            app.notifyBundleChanged();
        } catch (Exception e) {
            LogStore.get().e(TAG, "Payload failed", e);
            toast(context, "Exec error: " + e.getMessage());
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private static String bundleName(DexRunnerApp app) {
        BundleManager.BundleInfo info = app.getBundleManager().getCurrentBundle();
        return info != null ? info.meta.namePOC : "bundle";
    }

    private static void toast(Context context, String msg) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(context.getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    private static BundleManager.BundleInfo withOverride(
            BundleManager.BundleInfo original, String entryClass, String entryMethod) {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("version",    original.meta.version);
            o.put("namePOC",    original.meta.namePOC);
            o.put("entryFile",  original.meta.entryFile);
            o.put("entryPoint", entryClass  != null && !entryClass.isEmpty()
                    ? entryClass  : original.meta.entryPoint);
            o.put("method",     entryMethod != null && !entryMethod.isEmpty()
                    ? entryMethod : original.meta.method);
            o.put("classes",    original.meta.classes);
            o.put("dexes",      original.meta.dexes);
            o.put("date",       original.meta.date);
            o.put("signature",  original.meta.signature);
            return new BundleManager.BundleInfo(
                    BundleMeta.fromJson(o), original.dexFiles, original.signatureOk);
        } catch (Exception e) {
            return original;
        }
    }
}