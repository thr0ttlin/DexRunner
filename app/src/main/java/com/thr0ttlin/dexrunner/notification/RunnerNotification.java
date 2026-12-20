package com.thr0ttlin.dexrunner.notification;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.annotation.SuppressLint;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.bundle.BundleManager;
import com.thr0ttlin.dexrunner.ui.MainActivity;

public final class RunnerNotification {
    public static final int NOTIFICATION_ID = 4071;
    private static final String CHANNEL_ID = "dexrunner_execution";
    private static final String CHANNEL_NAME = "DexRunner";
    private static final int COLOR_READY = Color.rgb(46, 160, 67);
    private static final int COLOR_RUNNING = Color.rgb(33, 150, 243);
    private static final int COLOR_PENDING = Color.rgb(230, 160, 40);
    private static final int COLOR_IDLE = Color.GRAY;
    private RunnerNotification() {}

    public static void createChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) {return;}
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager.getNotificationChannel(CHANNEL_ID) != null) {return;}
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("DexRunner execution controls");
        manager.createNotificationChannel(channel);
    }

    /**
     * Normal notification with RUN action.
     */
    @SuppressLint("MissingPermission")
    public static void showReady(Context context) {
        createChannel(context);
        if (!canNotify(context)) {return;}

        DexRunnerApp app = (DexRunnerApp) context.getApplicationContext();
        BundleManager.BundleInfo bundle = app.getBundleManager().getCurrentBundle();

        String title = bundleTitle(bundle);
        String description;
        int color;
        boolean runnable = bundle != null && bundle.isRunnable();
        if (bundle == null) {
            color = COLOR_IDLE;     description = "No payload loaded";
        } else if (bundle.trustStatus == BundleManager.TrustStatus.PENDING_TRUST) {
            color = COLOR_PENDING;  description = "Signer verification required";
        } else if (bundle.trustStatus == BundleManager.TrustStatus.PENDING_UNSIGNED) {
            color = COLOR_PENDING;  description = "Unsigned bundle approval required";
        } else if (bundle.trustStatus == BundleManager.TrustStatus.UNSIGNED_ALLOWED) {
            color = COLOR_READY;    description = "Ready to run (unsigned)";
        } else {
            color = COLOR_READY;    description = "Ready to run";
        }

        NotificationCompat.Builder builder =
                new NotificationCompat.Builder(context, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(title).setContentText(description)
                        .setColor(color).setCategory(NotificationCompat.CATEGORY_SERVICE).setPriority(NotificationCompat.PRIORITY_LOW)
                        .setOngoing(false).setAutoCancel(false).setContentIntent(openAppIntent(context));

        if (runnable) { builder.addAction(android.R.drawable.ic_media_play, "RUN", actionIntent(context, RunnerActionReceiver.ACTION_RUN, 1)); }
        else { builder.addAction(0, bundle != null ? "VERIFY" : "OPEN", openAppIntent(context)); }
        builder.addAction(0, "EXIT", actionIntent(context, RunnerActionReceiver.ACTION_EXIT, 4));
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build());
    }

    /**
     * Foreground notification while payload executes.
     */
    public static android.app.Notification buildRunning(Context context, String title, String status) {
        createChannel(context);
        return new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(title != null && !title.trim().isEmpty() ? title : "DexRunner")
                .setContentText(status != null ? status : "Running").setColor(COLOR_RUNNING)
                .setCategory(NotificationCompat.CATEGORY_SERVICE).setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true).setContentIntent(openAppIntent(context))
                .addAction(android.R.drawable.ic_delete, "STOP", actionIntent(context, RunnerActionReceiver.ACTION_STOP, 2))
                .addAction(0, "EXIT", actionIntent(context, RunnerActionReceiver.ACTION_EXIT, 4))
                .build();
    }

    private static String bundleTitle(BundleManager.BundleInfo bundle) {
        if (bundle == null || bundle.meta == null || bundle.meta.namePOC == null || bundle.meta.namePOC.trim().isEmpty()) {
            return "DexRunner";
        }
        return bundle.meta.namePOC;
    }

    private static PendingIntent actionIntent(Context context, String action, int requestCode) {
        Intent intent = new Intent(context, RunnerActionReceiver.class);
        intent.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 24) {flags |= PendingIntent.FLAG_IMMUTABLE;}
        return PendingIntent.getBroadcast(context, requestCode, intent, flags);
    }

    private static PendingIntent openAppIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {flags |= PendingIntent.FLAG_IMMUTABLE;}
        return PendingIntent.getActivity(context, 3, intent, flags);
    }

    private static boolean canNotify(Context context) {
        if (Build.VERSION.SDK_INT >= 33) {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }
}
