package com.thr0ttlin.dexrunner;

import android.app.Application;
import android.app.ActivityManager;
import android.os.Build;
import android.os.Process;

import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import android.os.Handler;
import android.os.Looper;
//import com.google.firebase.FirebaseApp;

import java.lang.ref.WeakReference;
import com.thr0ttlin.dexrunner.bundle.BundleManager;
import com.thr0ttlin.dexrunner.logging.LogStore;
import com.thr0ttlin.dexrunner.logging.LogTags;
import com.thr0ttlin.dexrunner.ipc.PayloadBridgeService;
import com.thr0ttlin.dexrunner.notification.RunnerNotification;
import com.thr0ttlin.dexrunner.ui.UiRefreshCallback;

public class DexRunnerApp extends Application {
    private static final String PREFS        = "dexrunner_prefs";
    private static final String PREF_VERBOSE = "verbose_logging";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private BundleManager bundleManager;
    private volatile boolean executionActive;
    private volatile long executionGeneration;
    private volatile boolean exitRequested;
    private boolean mainProcess;

    /**
     * WeakReference so we never leak the Activity
     * Cleared automatically when MainActivity calls unregisterUiCallback()
     */
    private WeakReference<UiRefreshCallback> uiCallback = new WeakReference<>(null);

    @Override
    public void onCreate() {
        super.onCreate();
        mainProcess = detectMainProcess();
        LogStore.get().setVerboseDiagnostics(isVerbose());
        if (mainProcess) {
            // Remove the obsolete v1 shared signing secret
            // Format v2 stores only per-signer derived keys encrypted by Android Keystore
            // getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("bundle_secret").apply();

            bundleManager = new BundleManager(this);
            // Create /Android/data/<package>/files on the first app process start.
            BundleManager.getInboxDir(this);
            try { bundleManager.restoreLastBundle(); }
            catch (Exception e) { android.util.Log.e(LogTags.APP, "Unable to restore previous bundle", e); }
        }
        // The :payload process deliberately does not create BundleManager or
        // TrustedSignerStore. It only loads the already-approved active bundle.
        // initializeFirebase();
    }

    private boolean detectMainProcess() {
        String processName = null;
        if (Build.VERSION.SDK_INT >= 28) { processName = Application.getProcessName(); }
        else {
            ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (manager != null) {
                int pid = Process.myPid();
                java.util.List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
                if (processes != null) {
                    for (ActivityManager.RunningAppProcessInfo info : processes) {
                        if (info.pid == pid) {
                            processName = info.processName;
                            break;
                        }
                    }
                }
            }
            if (processName == null) processName = readOwnProcessName();
        }
        return getPackageName().equals(processName);
    }

    private String readOwnProcessName() {
        try (FileInputStream input = new FileInputStream("/proc/self/cmdline");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            int value; while ((value = input.read()) > 0) output.write(value);
            return new String(output.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
            return getPackageName();
        }
    }

    /**
     * FirebaseInitializer
     * Put app/google-service.json
     */
//    private void initializeFirebase() {
//        try {
//            FirebaseApp firebaseApp;
//            try {
//                firebaseApp = FirebaseApp.getInstance();
//            } catch (IllegalStateException e) {
//                firebaseApp = FirebaseApp.initializeApp(getApplicationContext());
//            }
//            if (firebaseApp == null) {
//                android.util.Log.e(LogTags.APP, "Firebase initialization failed: google-services.json is missing or Firebase configuration is invalid");
//                return;
//            }
//            android.util.Log.i(LogTags.APP, "Firebase initialized: " + firebaseApp.getOptions().getProjectId());
//        } catch (Exception e) {
//            android.util.Log.e(LogTags.APP, "Firebase initialization error", e);
//        }
//    }

    public BundleManager getBundleManager() {
        if (!mainProcess || bundleManager == null) {
            throw new IllegalStateException("BundleManager is available only in the main process");
        }
        return bundleManager;
    }

    public boolean isExecutionActive() { return executionActive; }
    public long getExecutionGeneration() { return executionGeneration; }
    public boolean isExitRequested() { return exitRequested; }
    public void setExitRequested(boolean requested) { exitRequested = requested; }
    public void registerUiCallback(UiRefreshCallback cb) { uiCallback = new WeakReference<>(cb); }
    public void unregisterUiCallback() { uiCallback = new WeakReference<>(null); }

    /**
     * Safe to call from any thread (BroadcastReceiver, background thread, etc).
     * Always posts to the main thread; silently does nothing if Activity is gone.
     */
    public void notifyBundleChanged() {
        if (exitRequested) return;
        mainHandler.post(() -> {
            if (exitRequested) return;
            if (!executionActive && mainProcess) RunnerNotification.showReady(this);
            UiRefreshCallback cb = uiCallback.get();
            if (cb != null) cb.onBundleChanged();
        });
    }

    /** Called only by the main-process bridge/controller. */
    public void notifyExecutionStateChanged(boolean running) {
        if (executionActive != running) executionGeneration++;
        executionActive = running;
        mainHandler.post(() -> {
            UiRefreshCallback cb = uiCallback.get();
            if (cb != null) cb.onExecutionStateChanged(running);
        });
    }

    public boolean isVerbose() { return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_VERBOSE, true); }
    public void setVerbose(boolean v) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_VERBOSE, v).apply();
        LogStore.get().setVerboseDiagnostics(v);
        if (mainProcess) PayloadBridgeService.updatePayloadVerboseDiagnostics(v);
    }
}