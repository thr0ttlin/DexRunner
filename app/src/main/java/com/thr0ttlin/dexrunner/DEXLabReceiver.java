package com.thr0ttlin.dexrunner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.Toast;

import java.io.File;

/**
 * Receives ADB broadcasts from the DEXLab VS Code extension.
 *
 * Actions:
 *   com.thr0ttlin.dexrunner.action.LOAD_BUNDLE
 *     --es bundle_path  /sdcard/DEXLab/payload.dexs
 *     --es signature    <hmac-sha256-hex>          (optional)
 *
 *   com.thr0ttlin.dexrunner.action.RUN_BUNDLE
 *     --es bundle_path  /sdcard/DEXLab/payload.dexs  (optional, uses last loaded if absent)
 *     --es entry_class  payload.Payload              (optional, overrides meta)
 *     --es entry_method run                          (optional, overrides meta)
 *     --es signature    <hmac-sha256-hex>            (optional)
 */
public class DEXLabReceiver extends BroadcastReceiver {

    private static final String TAG = MainActivity.TAG;

    static final String ACTION_LOAD = "com.thr0ttlin.dexrunner.action.LOAD_BUNDLE";
    static final String ACTION_RUN  = "com.thr0ttlin.dexrunner.action.RUN_BUNDLE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        Log.d(TAG, "Broadcast received: " + intent.getAction());

        // We need the Application instance which holds BundleManager
        DexRunnerApp app = (DexRunnerApp) context.getApplicationContext();
        boolean verbose = app.isVerbose();

        String action = intent.getAction();

        if (ACTION_LOAD.equals(action)) {
            handleLoad(context, app, intent, verbose);

        } else if (ACTION_RUN.equals(action)) {
            handleRun(context, app, intent, verbose);
        }
    }

    // ── LOAD ──────────────────────────────────────────────────────────────

    private void handleLoad(Context context, DexRunnerApp app, Intent intent, boolean verbose) {
        String bundlePath = intent.getStringExtra("bundle_path");
        String signature  = intent.getStringExtra("signature");

        if (bundlePath == null || bundlePath.isEmpty()) {
            Log.e(TAG, "LOAD_BUNDLE: bundle_path extra missing");
            toast(context, "DEXLab: missing bundle_path");
            return;
        }

        if (verbose) Log.d(TAG, "LOAD_BUNDLE: " + bundlePath + " sig=" + signature);

        File file = new File(bundlePath);
        try {
            app.getBundleManager().loadBundleFromFile(file, signature);
            BundleManager.BundleInfo info = app.getBundleManager().getCurrentBundle();
            String name = info != null ? info.meta.namePOC : "bundle";

            Log.i(TAG, "Bundle loaded via broadcast: " + name);
            toast(context, "Loaded: " + name);

            app.notifyBundleChanged();

        } catch (Exception e) {
            Log.e(TAG, "LOAD_BUNDLE failed", e);
            toast(context, "Load error: " + e.getMessage());
        }
    }

    // ── RUN ───────────────────────────────────────────────────────────────

    private void handleRun(Context context, DexRunnerApp app, Intent intent, boolean verbose) {
        String bundlePath   = intent.getStringExtra("bundle_path");
        String entryClass   = intent.getStringExtra("entry_class");
        String entryMethod  = intent.getStringExtra("entry_method");
        String signature    = intent.getStringExtra("signature");

        BundleManager bm = app.getBundleManager();

        // Optionally load a different bundle first
        if (bundlePath != null && !bundlePath.isEmpty()) {
            File file = new File(bundlePath);
            if (file.exists()) {
                try {
                    if (verbose) Log.d(TAG, "RUN_BUNDLE: loading " + bundlePath);
                    bm.loadBundleFromFile(file, signature);
                    BundleManager.BundleInfo loaded = bm.getCurrentBundle();
                    String name = loaded != null ? loaded.meta.namePOC : "bundle";
                    Log.i(TAG, "Bundle loaded for run: " + name);
                    toast(context, "Loaded: " + name);
                    app.notifyBundleChanged();
                } catch (Exception e) {
                    Log.e(TAG, "RUN_BUNDLE load failed", e);
                    toast(context, "Load error: " + e.getMessage());
                    return;
                }
            }
        }

        BundleManager.BundleInfo bundle = bm.getCurrentBundle();
        if (bundle == null) {
            Log.e(TAG, "RUN_BUNDLE: no bundle loaded");
            toast(context, "DEXLab: no bundle loaded");
            return;
        }

        // Allow broadcast to override meta entry point
        final BundleManager.BundleInfo effectiveBundle;
        if ((entryClass != null && !entryClass.isEmpty()) ||
                (entryMethod != null && !entryMethod.isEmpty())) {
            effectiveBundle = new BundleManager.BundleInfo(
                    buildOverrideMeta(bundle.meta, entryClass, entryMethod),
                    bundle.dexFiles,
                    bundle.signatureOk
            );
        } else {
            effectiveBundle = bundle;
        }

        String pocName = effectiveBundle.meta.namePOC;
        if (verbose) Log.d(TAG, "RUN_BUNDLE: running " + pocName
                + " class=" + effectiveBundle.meta.entryPoint
                + " method=" + effectiveBundle.meta.method);

        toast(context, "Running: " + pocName);

        try {
            PayloadExecutor.execute(context, effectiveBundle, verbose);
            Log.i(TAG, "Payload executed successfully: " + pocName);
        } catch (Exception e) {
            Log.e(TAG, "Payload execution failed", e);
            toast(context, "Exec error: " + e.getMessage());
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private static void toast(Context context, String msg) {
        // Toast from a BroadcastReceiver must post on main thread
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        main.post(() -> Toast.makeText(context.getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    private static BundleMeta buildOverrideMeta(BundleMeta original,
                                                String entryClass,
                                                String entryMethod) {
        // Re-construct via JSON override
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("version",    original.version);
            o.put("namePOC",    original.namePOC);
            o.put("entryFile",  original.entryFile);
            o.put("entryPoint", entryClass  != null && !entryClass.isEmpty()  ? entryClass  : original.entryPoint);
            o.put("method",     entryMethod != null && !entryMethod.isEmpty() ? entryMethod : original.method);
            o.put("classes",    original.classes);
            o.put("dexes",      original.dexes);
            o.put("date",       original.date);
            o.put("signature",  original.signature);
            return BundleMeta.fromJson(o);
        } catch (Exception e) {
            return original;
        }
    }
}