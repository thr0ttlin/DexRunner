package com.thr0ttlin.dexrunner;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.SwitchCompat;

/**
 * Separates all view-binding and UI-event logic from MainActivity.
 */
public class MainUiBinder {

    private final MainActivity   activity;
    private final BundleManager  bundleManager;

    // status bar
    private TextView tvStatus;
    private View     vIndicator;

    // bundle info panel
    private TextView tvBundleName;
    private TextView tvBundleAuthor;
    private TextView tvBundleEntry;
    private TextView tvBundleStats;
    private TextView tvBundleDate;
    private TextView tvBundleSig;
    private View     vSigIndicator;

    // verbose toggle
    private SwitchCompat swVerbose;

    public MainUiBinder(MainActivity activity, BundleManager bundleManager) {
        this.activity      = activity;
        this.bundleManager = bundleManager;
    }

    // ── bind ──────────────────────────────────────────────────────────────

    public void bind() {
        tvStatus    = activity.findViewById(R.id.tvStatus);
        vIndicator  = activity.findViewById(R.id.vIndicator);

        tvBundleName    = activity.findViewById(R.id.tvBundleName);
        tvBundleAuthor  = activity.findViewById(R.id.tvBundleAuthor);
        tvBundleEntry   = activity.findViewById(R.id.tvBundleEntry);
        tvBundleStats   = activity.findViewById(R.id.tvBundleStats);
        tvBundleDate    = activity.findViewById(R.id.tvBundleDate);
        tvBundleSig     = activity.findViewById(R.id.tvBundleSig);
        vSigIndicator   = activity.findViewById(R.id.vSigIndicator);

        swVerbose = activity.findViewById(R.id.swVerbose);
        swVerbose.setChecked(activity.isVerbose());
        swVerbose.setOnCheckedChangeListener((btn, isChecked) -> {
            activity.setVerbose(isChecked);
            ((DexRunnerApp) activity.getApplication()).setVerbose(isChecked);
        });

        activity.findViewById(R.id.btnLoadBundle)
                .setOnClickListener(v -> activity.pickBundleFile());

        activity.findViewById(R.id.btnRun)
                .setOnClickListener(v -> activity.runCurrentPayload());

        activity.findViewById(R.id.btnClearBundle)
                .setOnClickListener(v -> confirmClear());

        activity.findViewById(R.id.btnViewLog)
                .setOnClickListener(v -> activity.moveToLog());

        setIdleState();
    }

    public void unbind() {
        // nothing to unregister — callback lifecycle handled by MainActivity.onPause/onResume
    }

    // ── bundle info panel ─────────────────────────────────────────────────

    @SuppressLint("SetTextI18n")
    public void refreshBundleInfo() {
        BundleManager.BundleInfo info = bundleManager.getCurrentBundle();

        if (info == null) {
            tvBundleName.setText("No bundle loaded");
            tvBundleEntry.setText("—");
            tvBundleStats.setText("—");
            tvBundleDate.setText("—");
            tvBundleAuthor.setText("—");
            tvBundleSig.setText("—");
            vSigIndicator.setBackgroundColor(0xFF888888);
            setIdleState();
            return;
        }

        BundleMeta m = info.meta;
        tvBundleName.setText(m.namePOC);
        tvBundleEntry.setText(m.entryPoint + "." + m.method + "()");
        tvBundleStats.setText(m.dexes + " dex file(s)  ·  " + m.classes + " classes");

        String dateShort = m.date.length() > 10 ? m.date.substring(0, 19).replace("T", "  ") : m.date;
        tvBundleDate.setText("Packed: " + dateShort);
        tvBundleAuthor.setText("Author: " + m.authorPOC);

        if (info.signatureOk) {
            tvBundleSig.setText("✓ Signature valid");
            vSigIndicator.setBackgroundColor(0xFF4CAF50);
        } else {
            tvBundleSig.setText("✗ Signature invalid / not verified");
            vSigIndicator.setBackgroundColor(0xFFF44336);
        }

        setReadyState(m.namePOC);
    }

    // ── status helpers ─────────────────────────────────────────────────────

    @SuppressLint("SetTextI18n")
    void setIdleState() {
        activity.runOnUiThread(() -> {
            tvStatus.setText("Idle — no bundle loaded");
            vIndicator.setBackgroundColor(0xFF9E9E9E);
        });
    }

    @SuppressLint("SetTextI18n")
    void setReadyState(String name) {
        activity.runOnUiThread(() -> {
            tvStatus.setText("Ready: " + name);
            vIndicator.setBackgroundColor(0xFF2196F3);
        });
    }

    @SuppressLint("SetTextI18n")
    void setInfoState(String text) {
        activity.runOnUiThread(() -> {
            tvStatus.setText(text);
            vIndicator.setBackgroundColor(0xFFFFC107);
        });
    }

    @SuppressLint("SetTextI18n")
    void setSuccessState(String text) {
        activity.runOnUiThread(() -> {
            tvStatus.setText(text);
            vIndicator.setBackgroundColor(0xFF4CAF50);
        });
    }

    @SuppressLint("SetTextI18n")
    void setErrorState(String text) {
        activity.runOnUiThread(() -> {
            tvStatus.setText("Error: " + text);
            vIndicator.setBackgroundColor(0xFFF44336);
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
        });
    }

    // ── confirm clear ─────────────────────────────────────────────────────

    private void confirmClear() {
        new androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("Clear bundle")
                .setMessage("Unload current bundle and delete cached DEX files?")
                .setPositiveButton("Clear", (d, w) -> {
                    bundleManager.clearBundleFiles();
                    refreshBundleInfo();
                    Toast.makeText(activity, "Bundle cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}