package com.thr0ttlin.dexrunner;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;

public class MainActivity extends AppCompatActivity implements UiRefreshCallback {

    private static final int REQ_PICK_BUNDLE = 1001;
    static final String TAG = "DexRunner";

    private BundleManager bundleManager;
    private MainUiBinder  ui;
    private DexRunnerApp  app;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        app           = (DexRunnerApp) getApplication();
        bundleManager = app.getBundleManager();

        ui = new MainUiBinder(this, bundleManager);
        ui.bind();
        ui.refreshBundleInfo();

        if (isVerbose()) log("MainActivity created");
    }

    // Register callback only while Activity is visible — no leaks, no stale updates
    @Override
    protected void onResume() {
        super.onResume();
        app.registerUiCallback(this);
        // Refresh in case a bundle was loaded while we were in the background
        ui.refreshBundleInfo();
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
    }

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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        if (requestCode == REQ_PICK_BUNDLE) {
            handleBundleUri(uri, null);
        }
    }

    // ── bundle loading ────────────────────────────────────────────────────

    void handleBundleUri(Uri uri, @Nullable String signature) {
        try {
            if (isVerbose()) log("Loading bundle from URI: " + uri);
            bundleManager.loadBundle(uri, signature);

            BundleManager.BundleInfo info = bundleManager.getCurrentBundle();
            String name = info != null ? info.meta.namePOC : "bundle";
            if (isVerbose()) log("Bundle loaded: " + name);

            Toast.makeText(this, "Loaded: " + name, Toast.LENGTH_SHORT).show();
            // Direct call — we are on the main thread already (picker result)
            ui.refreshBundleInfo();

        } catch (Exception ex) {
            logError("Bundle load failed", ex);
            ui.setErrorState("Load error: " + ex.getMessage());
        }
    }

    void handleBundleFile(File file, @Nullable String signature) {
        try {
            if (isVerbose()) log("Loading bundle from file: " + file.getAbsolutePath());
            bundleManager.loadBundleFromFile(file, signature);

            BundleManager.BundleInfo info = bundleManager.getCurrentBundle();
            String name = info != null ? info.meta.namePOC : "bundle";
            if (isVerbose()) log("Bundle loaded: " + name);

            Toast.makeText(this, "Loaded: " + name, Toast.LENGTH_SHORT).show();
            ui.refreshBundleInfo();

        } catch (Exception ex) {
            logError("Bundle load (file) failed", ex);
            runOnUiThread(() -> ui.setErrorState("Load error: " + ex.getMessage()));
        }
    }

    // ── payload execution ─────────────────────────────────────────────────

    void runCurrentPayload() {
        BundleManager.BundleInfo bundle = bundleManager.getCurrentBundle();
        if (bundle == null) {
            ui.setErrorState("No bundle loaded");
            return;
        }

        String pocName = bundle.meta.namePOC;
        if (isVerbose()) log("Executing: " + pocName
                + "  class=" + bundle.meta.entryPoint
                + "  method=" + bundle.meta.method);

        Toast.makeText(this, "Running: " + pocName, Toast.LENGTH_SHORT).show();
        ui.setInfoState("Running " + pocName + "…");

        try {
            PayloadExecutor.execute(this, bundle, isVerbose());
            ui.setSuccessState("Executed: " + pocName);
        } catch (Exception ex) {
            logError("Payload execution failed", ex);
            ui.setErrorState("Exec error: " + ex.getMessage());
        }
    }
}