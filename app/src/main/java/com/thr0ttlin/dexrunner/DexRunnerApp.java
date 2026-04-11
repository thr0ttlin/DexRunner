package com.thr0ttlin.dexrunner;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;

public class DexRunnerApp extends Application {

    private static final String PREFS        = "dexrunner_prefs";
    private static final String PREF_VERBOSE = "verbose_logging";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private BundleManager bundleManager;

    /**
     * WeakReference so we never leak the Activity.
     * Cleared automatically when MainActivity calls unregisterUiCallback().
     */
    private WeakReference<UiRefreshCallback> uiCallback = new WeakReference<>(null);

    @Override
    public void onCreate() {
        super.onCreate();
        bundleManager = new BundleManager(this);
    }

    // ── BundleManager ─────────────────────────────────────────────────────

    public BundleManager getBundleManager() {
        return bundleManager;
    }

    // ── UI refresh ────────────────────────────────────────────────────────

    public void registerUiCallback(UiRefreshCallback cb) {
        uiCallback = new WeakReference<>(cb);
    }

    public void unregisterUiCallback() {
        uiCallback = new WeakReference<>(null);
    }

    /**
     * Safe to call from any thread (BroadcastReceiver, background thread, etc).
     * Always posts to the main thread; silently does nothing if Activity is gone.
     */
    public void notifyBundleChanged() {
        mainHandler.post(() -> {
            UiRefreshCallback cb = uiCallback.get();
            if (cb != null) cb.onBundleChanged();
        });
    }

    // ── verbose logging ───────────────────────────────────────────────────

    public boolean isVerbose() {
        return getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_VERBOSE, true);
    }

    public void setVerbose(boolean v) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit().putBoolean(PREF_VERBOSE, v).apply();
    }
}