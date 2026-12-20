package com.thr0ttlin.dexrunner.ui;

import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;
import android.widget.EditText;
import android.text.InputType;
import java.util.Arrays;
import androidx.core.content.ContextCompat;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AlertDialog;

import java.io.File;
import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.R;
import com.thr0ttlin.dexrunner.bundle.BundleManager;
import com.thr0ttlin.dexrunner.execution.PayloadExecutionService;
import com.thr0ttlin.dexrunner.logging.LogStore;
import com.thr0ttlin.dexrunner.logging.LogTags;
import com.thr0ttlin.dexrunner.notification.RunnerNotification;

public class MainActivity extends AppCompatActivity implements UiRefreshCallback {
    private static final int REQ_PICK_BUNDLE = 1001;
    private static final String TAG = LogTags.APP;
    private BundleManager bundleManager;
    private MainUiBinder  ui;
    private DexRunnerApp  app;
    private static final int REQ_NOTIFICATIONS = 5001;
    private boolean trustDialogShowing;
    private boolean backgroundExemptionPromptShown;
    private boolean awaitingBatteryOptimizationSettings;

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            return;
        }
        RunnerNotification.showReady(this);
        requestBackgroundExecutionExemptionIfNeeded();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                RunnerNotification.showReady(this);
            }
            requestBackgroundExecutionExemptionIfNeeded();
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        return powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestBackgroundExecutionExemptionIfNeeded() {
        if (backgroundExemptionPromptShown || isFinishing() || isDestroyed() || isIgnoringBatteryOptimizations()) {
            return;
        }

        backgroundExemptionPromptShown = true;
        new AlertDialog.Builder(this)
                .setTitle("Allow background execution")
                .setMessage("DexRunner needs permission to ignore battery optimizations so it can start its foreground" +
                        " service from DEXLab broadcast commands while the app is in the background.\n\n" +
                        "Without this exemption, Android 12+ may reject remote requests.")
                .setPositiveButton("Continue", (dialog, which) -> openBatteryOptimizationSettings())
                .setNegativeButton("Not now", null)
                .show();
    }

    private void openBatteryOptimizationSettings() {
        Intent request = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
        request.setData(Uri.parse("package:" + getPackageName()));
        try {
            awaitingBatteryOptimizationSettings = true;
            startActivity(request);
        } catch (ActivityNotFoundException | SecurityException e) {
            awaitingBatteryOptimizationSettings = true;
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (ActivityNotFoundException | SecurityException fallbackError) {
                awaitingBatteryOptimizationSettings = false;
                logError("Battery optimization settings are unavailable", fallbackError);
                Toast.makeText(this, "Open system battery settings and allow unrestricted background activity for DexRunner", Toast.LENGTH_LONG).show();
            }
        }
    }
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        app           = (DexRunnerApp) getApplication();
        bundleManager = app.getBundleManager();

        ui = new MainUiBinder(this, bundleManager);
        ui.bind();
        ui.refreshBundleInfo();

        requestNotificationPermission();
        if (isVerbose()) log("MainActivity created");
    }

    // Register callback only while Activity is visible — no leaks, no stale updates
    @Override
    protected void onResume() {
        super.onResume();
        if (awaitingBatteryOptimizationSettings) {
            awaitingBatteryOptimizationSettings = false;
            if (isIgnoringBatteryOptimizations()) {
                Toast.makeText(this, "Background execution enabled", Toast.LENGTH_SHORT).show();
            }
        }
        app.registerUiCallback(this);
        // Refresh in case a bundle was loaded while we were in the background
        ui.refreshBundleInfo();
        showPendingBundleDecision();
    }

    @Override
    protected void onPause() {
        super.onPause();
        app.unregisterUiCallback();
    }

    @Override
    protected void onDestroy() {
        ui.unbind();
        super.onDestroy();
    }

    // ── UiRefreshCallback ─────────────────────────────────────────────────

    /**
     * Called by DexRunnerApp.notifyBundleChanged() — always on the main thread.
     */
    @Override
    public void onBundleChanged() {
        ui.refreshBundleInfo();
        showPendingBundleDecision();
    }

    @Override
    public void onExecutionStateChanged(boolean running) { ui.refreshExecutionState(running); }

    // ── helpers ───────────────────────────────────────────────────────────

    public boolean isVerbose() { return app.isVerbose(); }
    public void setVerbose(boolean v) { app.setVerbose(v); }
    public void log(String msg)                    { Log.d(TAG, msg); }
    public void logError(String msg, Throwable t)  { Log.e(TAG, msg, t); }

    // ── file picker ───────────────────────────────────────────────────────

    void pickBundleFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_PICK_BUNDLE);
    }

    void moveToLog() {
        Intent intent = new Intent(MainActivity.this, LogActivity.class);
        startActivity(intent);
    }

    void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        if (requestCode == REQ_PICK_BUNDLE) { handleBundleUri(uri); }
    }

    // ── bundle loading ────────────────────────────────────────────────────

    void handleBundleUri(Uri uri) {
        try {
            if (isVerbose()) log("Loading bundle from URI: " + uri);
            bundleManager.loadBundle(uri);

            BundleManager.BundleInfo info = bundleManager.getCurrentBundle();
            String name = info != null ? info.meta.namePOC : "bundle";
            if (isVerbose()) log("Bundle loaded: " + name);

            app.notifyBundleChanged();
            Toast.makeText(this,
                    info != null && info.isRunnable() ? "Loaded: " + name : "Loaded; verification required",
                    Toast.LENGTH_SHORT).show();
            // Direct call — we are on the main thread already (picker result)
            ui.refreshBundleInfo();
            showPendingBundleDecision();

        } catch (Exception ex) {
            logError("Bundle load failed", ex);
            ui.refreshBundleInfo();
            ui.setErrorState("Load error: " + ex.getMessage());
        }
    }

    private void showPendingBundleDecision() {
        if (isFinishing() || isDestroyed() || trustDialogShowing) return;
        BundleManager.BundleInfo bundle = bundleManager.getCurrentBundle();
        if (bundle == null) return;

        if (bundle.trustStatus == BundleManager.TrustStatus.PENDING_TRUST) {
            showSignerPasswordDialog(bundle);
        } else if (bundle.trustStatus == BundleManager.TrustStatus.PENDING_UNSIGNED) {
            showUnsignedBundleDialog(bundle);
        }
    }

    private void showSignerPasswordDialog(BundleManager.BundleInfo bundle) {
        trustDialogShowing = true;

        EditText passwordInput = new EditText(this);
        passwordInput.setSingleLine(true);
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordInput.setHint("DEXLab signing password");
        int horizontal = (int) (24 * getResources().getDisplayMetrics().density);
        int bottomPadding = (int) (8 * getResources().getDisplayMetrics().density);
        passwordInput.setPadding(horizontal, 0, horizontal, bottomPadding);

        String shortId = bundle.meta.signerId != null && bundle.meta.signerId.length() > 23
                ? bundle.meta.signerId.substring(0, 23) + "…" : bundle.meta.signerId;

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Signer verification required")
                .setMessage("DexRunner needs to verify signer " + shortId + ". This may be a new signer or a changed signing profile.\n\n"
                        + "Enter the signing password used in DEXLab. DexRunner stores only a protected verification key, not your password.")
                .setView(passwordInput)
                .setPositiveButton("Verify", null)
                .setNegativeButton("Cancel", null)
                .create();

        dialog.setOnDismissListener(ignored -> trustDialogShowing = false);
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int passwordLength = passwordInput.getText().length();
            if (passwordLength == 0) { passwordInput.setError("Enter the signing password"); return; }

            char[] password = new char[passwordLength];
            passwordInput.getText().getChars(0, passwordLength, password, 0);
            passwordInput.setText("");
            passwordInput.setEnabled(false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            dialog.setCancelable(false);
            dialog.setMessage("Verifying signature and DEX hashes…");

            new Thread(() -> {
                try {
                    BundleManager.BundleInfo accepted = bundleManager.acceptPendingSigner(password);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        dialog.dismiss();
                        ui.refreshBundleInfo();
                        app.notifyBundleChanged();
                        Toast.makeText(this, "Signer trusted: " + accepted.meta.namePOC, Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        passwordInput.setEnabled(true);
                        passwordInput.setError("Verification failed");
                        dialog.setMessage(e.getMessage() + "\n\nEnter the password and try again.");
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                        dialog.setCancelable(true);
                        logError("Signer verification failed", e);
                    });
                } finally {
                    Arrays.fill(password, '\0');
                }
            }, "DexRunner-SignerVerify").start();
        }));
        dialog.show();
        passwordInput.requestFocus();
    }

    private void showUnsignedBundleDialog(BundleManager.BundleInfo bundle) {
        trustDialogShowing = true;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Unsigned bundle")
                .setMessage("“" + bundle.meta.namePOC + "” has no signature. Its publisher and integrity cannot be authenticated.\n\nAllow this bundle to be loaded anyway?")
                .setPositiveButton("Allow this bundle", (d, which) -> {
                    try {
                        bundleManager.allowPendingUnsignedBundle();
                        ui.refreshBundleInfo();
                        app.notifyBundleChanged();
                        Toast.makeText(this, "Unsigned bundle allowed for this load", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        logError("Unable to allow unsigned bundle", e);
                        ui.setErrorState(e.getMessage());
                    }
                })
                .setNegativeButton("Reject", (d, which) -> {
                    bundleManager.clearBundleFiles();
                    ui.refreshBundleInfo();
                })
                .create();
        dialog.setOnDismissListener(ignored -> trustDialogShowing = false);
        dialog.show();
    }

    // ── payload execution ─────────────────────────────────────────────────

    void toggleCurrentPayload() {
        if (app.isExecutionActive()) { PayloadExecutionService.requestStop(this);
        } else { runCurrentPayload(); }
    }

    void runCurrentPayload() {
        BundleManager.BundleInfo bundle =bundleManager.getCurrentBundle();
        if (bundle == null) {
            ui.setErrorState("No bundle loaded");
            return;
        }
        if (!bundle.isRunnable()) {
            showPendingBundleDecision();
            ui.setInfoState("Bundle verification is required before execution");
            return;
        }

        String pocName = bundle.meta.namePOC;
        try {
            Intent intent = new Intent(this, PayloadExecutionService.class);
            intent.setAction(PayloadExecutionService.ACTION_RUN);
            intent.putExtra("verbose", app.isVerbose());
            app.notifyExecutionStateChanged(true);
            ContextCompat.startForegroundService(this, intent);
            Toast.makeText(this, "Starting: " + pocName, Toast.LENGTH_SHORT).show();
//            ui.setInfoState("Starting " + pocName + "...");
        } catch (Exception e) {
            app.notifyExecutionStateChanged(false);
            logError("Unable to start execution service", e);
            ui.setErrorState("Service error: " + e.getMessage());
        }
    }
}
