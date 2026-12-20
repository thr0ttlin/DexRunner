package com.thr0ttlin.dexrunner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import androidx.core.content.ContextCompat;

import java.io.File;

import com.thr0ttlin.dexrunner.logging.LogStore;
import com.thr0ttlin.dexrunner.bundle.BundleManager;
import com.thr0ttlin.dexrunner.execution.PayloadExecutionService;
import com.thr0ttlin.dexrunner.logging.LogTags;

/**
 * Receives ADB broadcasts from the DEXLab VS Code extension.
 * <p>
 * ── Actions ───────────────────────────────────
 * <p>
 * LOAD_BUNDLE:
 * <p>
 *   adb shell am broadcast \
 *     -a com.thr0ttlin.dexrunner.action.LOAD_BUNDLE \
 *     -n com.thr0ttlin.dexrunner/.DEXLabReceiver
 * <p>
 *   Loads the newest .dexs file from BundleManager.getInboxDir(context).
 * <p>
 * RUN_BUNDLE:
 * <p>
 *   adb shell am broadcast \
 *     -a com.thr0ttlin.dexrunner.action.RUN_BUNDLE \
 *     -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
 *     --es entry_class <class>   (optional, overrides metadata) \
 *     --es entry_method <method> (optional, overrides metadata)
 */
public class DEXLabReceiver extends BroadcastReceiver {
    private static final String TAG = LogTags.APP;
    static final String ACTION_LOAD = "com.thr0ttlin.dexrunner.action.LOAD_BUNDLE";
    static final String ACTION_RUN = "com.thr0ttlin.dexrunner.action.RUN_BUNDLE";
    static final String ACTION_DIAG = "com.thr0ttlin.dexrunner.action.DIAG";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        String action = intent.getAction();
        LogStore.get().d(TAG, "Broadcast: " + action);

        DexRunnerApp app = (DexRunnerApp) context.getApplicationContext();
        boolean verbose = app.isVerbose();

        switch (action) {
            case ACTION_LOAD:
                handleLoad(context, app, verbose);
                break;
            case ACTION_RUN:
                handleRun(context, intent);
                break;
            case ACTION_DIAG:
                handleDiag(context);
                break;
        }
    }

    // ── DIAG ──────────────────────────────────────────────────────────────

    private void handleDiag(Context context) {
        File inboxDir = BundleManager.getInboxDir(context);
        LogStore.get().i(TAG, "=== DIAG ===");
        LogStore.get().i(TAG, "inboxDir exists=" + inboxDir.exists() + " path=" + inboxDir.getAbsolutePath());
        File[] files = inboxDir.listFiles();
        if (files == null) { LogStore.get().i(TAG, "listFiles() returned null (no access or empty)"); }
        else {
            LogStore.get().i(TAG, "listFiles() count=" + files.length);
            for (File f : files) LogStore.get().i(TAG, "  " + f.getName() + " size=" + f.length());
        }
        // Also check getExternalFilesDirs (all volumes)
        File[] extDirs = context.getExternalFilesDirs(null);
        for (File d : extDirs) { LogStore.get().i(TAG, "externalFilesDir: " + (d != null ? d.getAbsolutePath() : "null")); }
        LogStore.get().i(TAG, "=== END DIAG ===");
        toast(context, "Diag logged — check logcat DexRunner");
    }

    private void handleLoad(Context context, DexRunnerApp app, boolean verbose) {
        try {
            File bundleFile = findLatestBundle(context);
            if (verbose) LogStore.get().d(TAG, "LOAD_BUNDLE: " + bundleFile.getAbsolutePath());

            app.getBundleManager().loadBundleFromFile(bundleFile);
            BundleManager.BundleInfo bundle = app.getBundleManager().getCurrentBundle();
            if (bundle == null) throw new IllegalStateException("Bundle load produced no state");

            switch (bundle.trustStatus) {
                case TRUSTED:
                    toast(context, "Loaded and verified: " + bundle.meta.namePOC);
                    break;
                case PENDING_TRUST:
                    toast(context, "Loaded: open DexRunner to verify the signer");
                    break;
                case PENDING_UNSIGNED:
                    toast(context, "Unsigned bundle: open DexRunner to approve or reject");
                    break;
                case UNSIGNED_ALLOWED:
                    toast(context, "Loaded unsigned bundle: " + bundle.meta.namePOC);
                    break;
            }
            LogStore.get().d(TAG, "Bundle received: " + bundle.meta.namePOC
                    + " | trust=" + bundle.trustStatus);
            app.notifyBundleChanged();
        } catch (Exception e) {
            LogStore.get().e(TAG, "LOAD_BUNDLE failed", e);
            app.notifyBundleChanged();
            toast(context, "Load error: " + e.getMessage());
        }
    }

    /**
     * DEXLab pushes bundles into the inbox directory. LOAD_BUNDLE intentionally
     * has no path extra, so use the most recently modified .dexs file.
     */
    private File findLatestBundle(Context context) throws Exception {
        File inboxDir = BundleManager.getInboxDir(context);
        File[] files = inboxDir.listFiles();
        if (files == null) { throw new Exception("Unable to list bundle directory: " + inboxDir.getAbsolutePath()); }

        File latest = null;
        for (File file : files) {
            if (!file.isFile() || !file.getName().endsWith(".dexs")) continue;
            if (latest == null
                    || file.lastModified() > latest.lastModified()
                    || (file.lastModified() == latest.lastModified()
                    && file.getName().compareTo(latest.getName()) > 0)) {
                latest = file;
            }
        }

        if (latest == null) { throw new Exception("No .dexs bundle found in: " + inboxDir.getAbsolutePath()); }
        return latest;
    }

    private void handleRun(Context context, Intent intent) {
        DexRunnerApp app = (DexRunnerApp) context.getApplicationContext();
        if (app.isExecutionActive()) {
            toast(context, "Payload is already running");
            return;
        }
        BundleManager.BundleInfo bundle = app.getBundleManager().getCurrentBundle();
        if (bundle == null) {
            toast(context, "No bundle loaded");
            return;
        }
        if (!bundle.isRunnable()) {
            app.notifyBundleChanged();
            toast(context, "Bundle verification is required before execution");
            return;
        }

        Intent serviceIntent = new Intent(context, PayloadExecutionService.class);
        serviceIntent.setAction(PayloadExecutionService.ACTION_RUN);
        serviceIntent.putExtra("verbose", app.isVerbose());
        app.notifyExecutionStateChanged(true);

        String[] extras = { "entry_class", "entry_method" };

        for (String key : extras) {
            String value = intent.getStringExtra(key);
            if (value != null) serviceIntent.putExtra(key, value);
        }

        try {
            ContextCompat.startForegroundService(context, serviceIntent);
            LogStore.get().i(TAG, "Payload execution service started");
        } catch (Exception e) {
            app.notifyExecutionStateChanged(false);
            app.notifyBundleChanged();
            LogStore.get().e(TAG, "Unable to start execution service", e);
            toast(context, "Service error: " + e.getMessage());
        }
    }

    private static void toast(Context context, String msg) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(context.getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }
}
