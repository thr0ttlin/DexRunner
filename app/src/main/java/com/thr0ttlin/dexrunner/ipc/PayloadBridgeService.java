package com.thr0ttlin.dexrunner.ipc;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import com.thr0ttlin.dexrunner.logging.LogStore;
import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.notification.RunnerNotification;

/** Main-process IPC endpoint for state and log messages from :payload. */
public final class PayloadBridgeService extends Service {
    private static volatile PayloadBridgeService instance;
    public static final int MSG_REGISTER = 1;
    public static final int MSG_LOG = 2;
    public static final int MSG_STATE = 3;
    public static final int MSG_SET_VERBOSE = 4;

    public static final int STATE_IDLE = 0;
    public static final int STATE_RUNNING = 1;
    public static final int STATE_STOPPING = 2;

    public static final String KEY_LOG_LEVEL = "level";
    public static final String KEY_LOG_TAG = "tag";
    public static final String KEY_LOG_MESSAGE = "message";

    private final Handler handler = new Handler(Looper.getMainLooper(), this::handleMessage);
    private final Messenger messenger = new Messenger(handler);
    private android.os.IBinder payloadToken;
    private android.os.IBinder.DeathRecipient deathRecipient;
    private Messenger payloadMessenger;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public IBinder onBind(Intent intent) { return messenger.getBinder(); }

    public static void updatePayloadVerboseDiagnostics(boolean enabled) {
        PayloadBridgeService service = instance;
        if (service != null) service.sendVerboseDiagnostics(enabled);
    }

    private void sendVerboseDiagnostics(boolean enabled) {
        Messenger target = payloadMessenger;
        if (target == null) return;
        Message message = Message.obtain(null, MSG_SET_VERBOSE);
        message.arg1 = enabled ? 1 : 0;
        try { target.send(message); }
        catch (RemoteException ignored) { payloadMessenger = null; }
    }

    private boolean handleMessage(Message message) {
        DexRunnerApp app = (DexRunnerApp) getApplication();
        switch (message.what) {
            case MSG_REGISTER:
                if (watchPayloadProcess(message.replyTo)) {
                    app.notifyExecutionStateChanged(true);
                }
                return true;
            case MSG_LOG:
                android.os.Bundle data = message.getData();
                LogStore.get().appendRemote(
                        data.getInt(KEY_LOG_LEVEL, LogStore.Level.INFO.ordinal()),
                        data.getString(KEY_LOG_TAG, "Payload"),
                        data.getString(KEY_LOG_MESSAGE, "")
                );
                return true;
            case MSG_STATE:
                int state = message.arg1;
                android.os.IBinder sender = message.replyTo != null ? message.replyTo.getBinder() : null;
                if (payloadToken == null || payloadToken != sender) {
                    return true; // Only the currently registered execution process may update state.
                }
                app.notifyExecutionStateChanged(state != STATE_IDLE);
                if (state == STATE_IDLE) {
                    clearPayloadProcessToken(message.replyTo);
                    scheduleReadyNotification(app);
                }
                return true;
            default:
                return false;
        }
    }

    private boolean watchPayloadProcess(Messenger client) {
        if (client == null) return false;
        android.os.IBinder token = client.getBinder();
        if (payloadToken == token) {
            payloadMessenger = client;
            return true;
        }
        clearPayloadProcessToken(null);
        try {
            android.os.IBinder.DeathRecipient recipient = () -> handler.post(() -> {
                if (payloadToken == token) {
                    payloadToken = null;
                    payloadMessenger = null;
                    deathRecipient = null;
                    DexRunnerApp app = (DexRunnerApp) getApplication();
                    if (!app.isExitRequested()) {
                        LogStore.get().w("PayloadBridge", "Payload process terminated unexpectedly");
                        app.notifyExecutionStateChanged(false);
                        scheduleReadyNotification(app);
                    }
                }
            });
            token.linkToDeath(recipient, 0);
            payloadToken = token;
            payloadMessenger = client;
            deathRecipient = recipient;
            return true;
        } catch (RemoteException e) {
            DexRunnerApp app = (DexRunnerApp) getApplication();
            app.notifyExecutionStateChanged(false);
            scheduleReadyNotification(app);
            return false;
        }
    }


    private void scheduleReadyNotification(DexRunnerApp app) {
        if (app.isExitRequested()) return;
        long generation = app.getExecutionGeneration();
        handler.postDelayed(() -> {
            if (!app.isExitRequested()
                    && !app.isExecutionActive()
                    && app.getExecutionGeneration() == generation) {
                RunnerNotification.showReady(this);
            }
        }, 250L);
    }

    private void clearPayloadProcessToken(Messenger client) {
        if (client != null && payloadToken != client.getBinder()) return;
        if (payloadToken != null && deathRecipient != null) {
            payloadToken.unlinkToDeath(deathRecipient, 0);
        }
        payloadToken = null;
        payloadMessenger = null;
        deathRecipient = null;
    }

    @Override
    public void onDestroy() {
        clearPayloadProcessToken(null);
        if (instance == this) instance = null;
        super.onDestroy();
    }
}
