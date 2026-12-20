package com.thr0ttlin.dexrunner.notification;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.thr0ttlin.dexrunner.logging.LogStore;
import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.bundle.BundleManager;
import com.thr0ttlin.dexrunner.execution.PayloadExecutionService;
import com.thr0ttlin.dexrunner.ipc.PayloadBridgeService;

public class RunnerActionReceiver extends BroadcastReceiver {
    public static final String ACTION_RUN = "com.thr0ttlin.dexrunner.action.NOTIFICATION_RUN";
    public static final String ACTION_STOP = "com.thr0ttlin.dexrunner.action.NOTIFICATION_STOP";
    public static final String ACTION_EXIT = "com.thr0ttlin.dexrunner.action.NOTIFICATION_EXIT";
    public static final String TAG = "RunnerReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) { return; }
        String action = intent.getAction();
        if (ACTION_RUN.equals(action)) {
            LogStore.get().d(TAG, "RUN requested from notification");
            DexRunnerApp app = (DexRunnerApp) context.getApplicationContext();
            if (app.isExecutionActive()) {
                LogStore.get().w(TAG, "RUN ignored: payload is already running");
                return;
            }
            BundleManager.BundleInfo bundle = app.getBundleManager().getCurrentBundle();
            if (bundle == null || !bundle.isRunnable()) {
                RunnerNotification.showReady(context);
                return;
            }
            Intent serviceIntent = new Intent(context, PayloadExecutionService.class);
            serviceIntent.setAction(PayloadExecutionService.ACTION_RUN);
            serviceIntent.putExtra("verbose", app.isVerbose());
            app.notifyExecutionStateChanged(true);
            try {
                ContextCompat.startForegroundService(context, serviceIntent);
            } catch (Exception e) {
                app.notifyExecutionStateChanged(false);
                LogStore.get().e(TAG, "Unable to start execution service", e);
                RunnerNotification.showReady(context);
            }

        } else if (ACTION_STOP.equals(action)) {
            LogStore.get().d(TAG, "STOP requested from notification");
            PayloadExecutionService.requestStop(context);
        } else if (ACTION_EXIT.equals(action)) {
            requestExit(context);
        }
    }

    private static void requestExit(Context context) {
        Context appContext = context.getApplicationContext();
        DexRunnerApp app = (DexRunnerApp) appContext;
        app.setExitRequested(true);
        LogStore.get().d(TAG, "EXIT requested from notification");

        // Remove the notification immediately and prevent the bridge from
        // recreating the READY notification while the app is shutting down.
        NotificationManagerCompat.from(appContext).cancel(RunnerNotification.NOTIFICATION_ID);

        // Stop the execution process first. Its service destroys the process if
        // payload code is still running, matching the existing STOP behavior.
        try { appContext.stopService(new Intent(appContext, PayloadExecutionService.class)); }
        catch (Exception e) { LogStore.get().e(TAG, "Unable to stop payload service during EXIT", e); }

        // The bridge is bound by :payload and will normally disappear when that
        // process exits. Explicitly request its stop as well.
        try { appContext.stopService(new Intent(appContext, PayloadBridgeService.class)); }
        catch (Exception e) { LogStore.get().e(TAG, "Unable to stop payload bridge during EXIT", e); }

        // Remove the app task from Recents and finish all its activities.
        try {
            ActivityManager manager = (ActivityManager) appContext.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null) {
                for (ActivityManager.AppTask task : manager.getAppTasks()) {
                    task.finishAndRemoveTask();
                }
            }
        } catch (Exception e) { LogStore.get().e(TAG, "Unable to remove app task during EXIT", e); }

        // Let BroadcastReceiver.onReceive() return before terminating the main
        // process, otherwise Android may treat the broadcast as interrupted.
        new Handler(Looper.getMainLooper()).postDelayed(() -> Process.killProcess(Process.myPid()), 300L);
    }
}
