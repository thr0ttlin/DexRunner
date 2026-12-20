package com.thr0ttlin.dexrunner.execution;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import com.thr0ttlin.dexrunner.logging.LogStore;
import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.ipc.PayloadBridgeService;
import com.thr0ttlin.dexrunner.notification.RunnerNotification;

public class PayloadExecutionService extends Service {
    public static final String ACTION_RUN = "com.thr0ttlin.dexrunner.action.EXECUTE_PAYLOAD";
    private static final String TAG = "ExecutionService";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Messenger clientMessenger = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        if (message.what == PayloadBridgeService.MSG_SET_VERBOSE) {
            LogStore.get().setVerboseDiagnostics(message.arg1 != 0);
            return true;
        }
        return false;
    }));
    private volatile HandlerThread payloadThread;
    private volatile boolean stopRequested;
    private volatile int activeStartId;
    private Intent pendingRunCommand;
    private Messenger bridgeMessenger;
    private boolean bridgeBound;
    private boolean registeredWithBridge;

    private final ServiceConnection bridgeConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            bridgeMessenger = new Messenger(binder);
            LogStore.get().setRemoteMessenger(bridgeMessenger);

            if (payloadThread != null && payloadThread.isAlive() && registerWithBridge()) {
                sendState(PayloadBridgeService.STATE_RUNNING);
            }
            startPendingRun();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bridgeMessenger = null; registeredWithBridge = false;
            LogStore.get().setRemoteMessenger(null);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            bridgeMessenger = null; registeredWithBridge = false;
            LogStore.get().setRemoteMessenger(null);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            bridgeMessenger = null; registeredWithBridge = false;
            LogStore.get().setRemoteMessenger(null);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        LogStore.get().d(TAG, "Execution service created in :payload");
        RunnerNotification.createChannel(this);
        Intent bridge = new Intent(this, PayloadBridgeService.class);
        bridgeBound = bindService(bridge, bridgeConnection, Context.BIND_AUTO_CREATE);
        if (!bridgeBound) { LogStore.get().e(TAG, "Unable to bind to main-process bridge"); }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean verbose = intent != null
                ? intent.getBooleanExtra("verbose", true)
                : ((DexRunnerApp) getApplication()).isVerbose();
        LogStore.get().setVerboseDiagnostics(verbose);
        String action = intent != null ? intent.getAction() : null;
        if (!ACTION_RUN.equals(action)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        HandlerThread current = payloadThread;
        if ((current != null && current.isAlive()) || pendingRunCommand != null) {
            // Treat this as the most recent start request so stopSelf(startId)
            // can still remove the service when the active execution finishes.
            activeStartId = startId;
            LogStore.get().w(TAG, "Payload is already running or starting");
            return START_NOT_STICKY;
        }

        activeStartId = startId;
        stopRequested = false;
        pendingRunCommand = intent != null ? new Intent(intent) : new Intent(ACTION_RUN);

        // The foreground notification is posted immediately; the payload name
        // is filled in after the service reads the active bundle metadata.
        startForeground(
                RunnerNotification.NOTIFICATION_ID,
                RunnerNotification.buildRunning(this, "DexRunner", "Preparing payload...")
        );

        if (!bridgeBound) {
            LogStore.get().e(TAG, "Main-process bridge is unavailable");
            sendState(PayloadBridgeService.STATE_IDLE);
            finishWithoutExecution(startId);
            return START_NOT_STICKY;
        }
        startPendingRun();
        return START_NOT_STICKY;
    }

    private void startPendingRun() {
        if (bridgeMessenger == null || pendingRunCommand == null) return;
        if (payloadThread != null && payloadThread.isAlive()) return;

        Intent command = pendingRunCommand;
        pendingRunCommand = null;
        stopRequested = false;
        if (!registerWithBridge()) {
            LogStore.get().e(TAG, "Unable to register execution process with main-process bridge");
            finishWithoutExecution(activeStartId);
            return;
        }

        HandlerThread thread = new HandlerThread("DexRunner-Payload");
        payloadThread = thread;
        thread.start();
        sendState(PayloadBridgeService.STATE_RUNNING);

        Handler payloadHandler = new Handler(thread.getLooper());
        if (!payloadHandler.post(() -> executePayload(command))) {
            LogStore.get().e(TAG, "Unable to schedule payload execution");
            payloadThread = null;
            thread.quitSafely();
            finishWithoutExecution(activeStartId);
        }
    }

    private void executePayload(Intent command) {
        String payloadName = "Unknown";
        try {
            if (stopRequested || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Execution cancelled before start");
            }

            PayloadBundleReader.LoadedPayload payload = PayloadBundleReader.loadAndExtract(this);
            payloadName = payload.name;

            String entryClass = command.getStringExtra("entry_class");
            String entryMethod = command.getStringExtra("entry_method");
            if (entryClass == null || entryClass.trim().isEmpty()) entryClass = payload.entryClass;
            if (entryMethod == null || entryMethod.trim().isEmpty()) entryMethod = payload.entryMethod;

            final String title = payloadName;
            mainHandler.post(() -> startForeground(
                    RunnerNotification.NOTIFICATION_ID,
                    RunnerNotification.buildRunning(this, title, "Executing: " + title)
            ));

            if (stopRequested || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Execution cancelled before entry point");
            }

            LogStore.get().i(TAG, "Executing: " + payloadName);
            LogStore.get().d(TAG, "Entry point: " + entryClass + "." + entryMethod);
            PayloadExecutor.execute(getApplicationContext(), payload.dexFiles,
                    entryClass, entryMethod, command.getBooleanExtra("verbose", true));
            LogStore.get().d(TAG, "Payload completed: " + payloadName);
        } catch (Throwable e) {
            if (stopRequested || Thread.currentThread().isInterrupted() || e instanceof InterruptedException) {
                LogStore.get().w(TAG, "Payload stopped: " + payloadName);
            } else {
                LogStore.get().e(TAG, "Payload execution failed", e);
            }
        } finally {
            // Flush final System.out.print()/System.err.print() fragments as well
            // as println() lines before reporting completion to the main process.
            try { System.out.flush(); } catch (Throwable ignored) {}
            try { System.err.flush(); } catch (Throwable ignored) {}
            mainHandler.post(this::finishExecution);
        }
    }

    private void finishWithoutExecution(int startId) {
        mainHandler.post(() -> {
            pendingRunCommand = null;
            stopForeground(true);
            if (registeredWithBridge) sendState(PayloadBridgeService.STATE_IDLE);
            int lastStartId = activeStartId > 0 ? activeStartId : startId;
            activeStartId = 0;
            stopSelf(lastStartId);
        });
    }

    private void finishExecution() {
        HandlerThread thread = payloadThread;
        payloadThread = null;
        stopRequested = false;
        if (thread != null) thread.quitSafely();

        LogStore.get().i(TAG, "Execution finished");
        if (registeredWithBridge) sendState(PayloadBridgeService.STATE_IDLE);
        stopForeground(true);
        int lastStartId = activeStartId;
        activeStartId = 0;
        stopSelf(lastStartId);
    }

    private boolean registerWithBridge() {
        if (registeredWithBridge) return true;
        if (bridgeMessenger == null) return false;
        Message register = Message.obtain(null, PayloadBridgeService.MSG_REGISTER);
        register.replyTo = clientMessenger;
        if (!sendToBridge(register)) return false;
        registeredWithBridge = true;
        return true;
    }

    private void sendState(int state) {
        Message message = Message.obtain(null, PayloadBridgeService.MSG_STATE);
        message.arg1 = state;
        message.replyTo = clientMessenger;
        sendToBridge(message);
    }

    private boolean sendToBridge(Message message) {
        Messenger target = bridgeMessenger;
        if (target == null) return false;
        try {
            target.send(message);
            return true;
        } catch (RemoteException e) {
            Log.e(TAG, "Unable to send message to main process", e);
            return false;
        }
    }

    /** Main-process entry point used by MainActivity and notification actions. */
    public static void requestStop(Context context) {
        Context appContext = context.getApplicationContext();
        DexRunnerApp app = (DexRunnerApp) appContext;
        Intent serviceIntent = new Intent(appContext, PayloadExecutionService.class);
        boolean wasActive = app.isExecutionActive();

        try {
            LogStore.get().i(TAG, "STOP requested by main process");
            // Stopping the service invokes onDestroy() in :payload. If payload code
            // is still running, onDestroy() terminates the entire execution process.
            boolean stopped = appContext.stopService(serviceIntent);
            if (wasActive || stopped) {
                long generation = app.getExecutionGeneration();
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    // Normally the bridge clears this state when :payload dies.
                    // This is a fallback for a stop during early service startup,
                    // before the payload process registered with the bridge.
                    if (app.isExecutionActive() && app.getExecutionGeneration() == generation) {
                        app.notifyExecutionStateChanged(false);
                    }
                    if (!app.isExecutionActive()) RunnerNotification.showReady(app);
                }, 500L);
            }
        } catch (Exception e) {
            Log.e(TAG, "Unable to stop payload service", e);
        }
    }

    @Override
    public void onDestroy() {
        HandlerThread thread = payloadThread;
        payloadThread = null;
        if (thread != null && thread.isAlive()) {
            stopRequested = true;
            thread.interrupt();
            thread.quitSafely();
            // The payload is not allowed to continue after its service is destroyed.
            super.onDestroy();
            Process.killProcess(Process.myPid());
            return;
        }

        if (registeredWithBridge) sendState(PayloadBridgeService.STATE_IDLE);
        LogStore.get().d(TAG, "Execution service destroyed");
        LogStore.get().setRemoteMessenger(null);
        if (bridgeBound) {
            try { unbindService(bridgeConnection); }
            catch (Exception ignored) {}
            bridgeBound = false;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
