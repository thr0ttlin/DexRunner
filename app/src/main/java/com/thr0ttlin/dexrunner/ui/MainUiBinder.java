package com.thr0ttlin.dexrunner.ui;

import android.annotation.SuppressLint;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;


import com.google.android.material.button.MaterialButton;
import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.R;
import com.thr0ttlin.dexrunner.bundle.BundleManager;
import com.thr0ttlin.dexrunner.bundle.BundleMeta;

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
    private View     layoutBundleEmpty;
    private View     layoutBundleDetails;
    private MaterialButton btnRun;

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
        layoutBundleEmpty   = activity.findViewById(R.id.layoutBundleEmpty);
        layoutBundleDetails = activity.findViewById(R.id.layoutBundleDetails);

        activity.findViewById(R.id.btnSettings)
                .setOnClickListener(v -> activity.openSettings());

        activity.findViewById(R.id.btnLoadBundle)
                .setOnClickListener(v -> activity.pickBundleFile());

//        activity.findViewById(R.id.btnRun)
//                .setOnClickListener(v -> activity.runCurrentPayload());
        btnRun = activity.findViewById(R.id.btnRun);
        btnRun.setOnClickListener(v -> activity.toggleCurrentPayload());

        activity.findViewById(R.id.btnClearBundle)
                .setOnClickListener(v -> confirmClear());

        activity.findViewById(R.id.btnViewLog)
                .setOnClickListener(v -> activity.moveToLog());

//        setIdleState();
        refreshExecutionState(((DexRunnerApp) activity.getApplication()).isExecutionActive());
    }

    public void unbind() {
        // nothing to unregister — callback lifecycle handled by MainActivity.onPause/onResume
    }

    // ── bundle info panel ─────────────────────────────────────────────────

    @SuppressLint("SetTextI18n")
    public void refreshBundleInfo() {
        BundleManager.BundleInfo info = bundleManager.getCurrentBundle();

        if (info == null) {
            layoutBundleDetails.setVisibility(View.GONE);
            layoutBundleEmpty.setVisibility(View.VISIBLE);
            tvBundleName.setText("No bundle loaded");
            tvBundleEntry.setText("—");
            tvBundleStats.setText("—");
            tvBundleDate.setText("—");
            tvBundleAuthor.setText("—");
            tvBundleSig.setText("—");
            vSigIndicator.setBackgroundColor(0xFF888888);
            refreshExecutionState(((DexRunnerApp) activity.getApplication()).isExecutionActive());
            return;
        }

        layoutBundleEmpty.setVisibility(View.GONE);
        layoutBundleDetails.setVisibility(View.VISIBLE);

        BundleMeta m = info.meta;
        tvBundleName.setText(m.namePOC);
        tvBundleEntry.setText(m.entryPoint + "." + m.method + "()");
        tvBundleStats.setText(m.dexCount + " dex file(s)  ·  " + m.classes + " classes");

        String dateShort = m.date.length() > 10 ? m.date.substring(0, 19).replace("T", "  ") : m.date;
        tvBundleDate.setText("Packed: " + dateShort);
        tvBundleAuthor.setText("Author: " + m.authorPOC);

        switch (info.trustStatus) {
            case TRUSTED:
                tvBundleSig.setText("✓ Signature verified · trusted signer");
                vSigIndicator.setBackgroundColor(0xFF4CAF50);
                break;
            case PENDING_TRUST:
                tvBundleSig.setText("! Signer verification required");
                vSigIndicator.setBackgroundColor(0xFFFFC107);
                break;
            case PENDING_UNSIGNED:
                tvBundleSig.setText("! Unsigned · explicit approval required");
                vSigIndicator.setBackgroundColor(0xFFFF9800);
                break;
            case UNSIGNED_ALLOWED:
                tvBundleSig.setText("⚠ Unsigned · allowed for this load only");
                vSigIndicator.setBackgroundColor(0xFFFF9800);
                break;
        }

        setReadyState(m.namePOC);
        refreshExecutionState(((DexRunnerApp) activity.getApplication()).isExecutionActive());
    }

    @SuppressLint("SetTextI18n")
    public void refreshExecutionState(boolean running) {
        if (btnRun != null) {
            if (running) {
                btnRun.setText("Stop Payload");
                btnRun.setIconResource(R.drawable.ic_stop);
            } else {
                btnRun.setText("Run Payload");
                btnRun.setIconResource(R.drawable.ic_play);
            }
        }
        refreshStatus(running);
    }

    @SuppressLint("SetTextI18n")
    private void refreshStatus(boolean running) {
        if (running) {
            tvStatus.setText("Working...");
            vIndicator.setBackgroundColor(0xFFFFC107);
            return;
        }

        BundleManager.BundleInfo info = bundleManager.getCurrentBundle();
        if (info == null) {
            setIdleState();
            return;
        }

        switch (info.trustStatus) {
            case TRUSTED:
                setReadyState(info.meta.namePOC);
                break;
            case PENDING_TRUST:
                setInfoState("Verification required: " + info.meta.namePOC);
                break;
            case PENDING_UNSIGNED:
                setInfoState("Unsigned bundle: approval required");
                break;
            case UNSIGNED_ALLOWED:
                setReadyState(info.meta.namePOC + " (unsigned)");
                break;
        }
    }

    // ── status helpers ─────────────────────────────────────────────────────

    @SuppressLint("SetTextI18n")
    void setIdleState() {
        activity.runOnUiThread(() -> {
            tvStatus.setText("Idle: no bundle loaded");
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

//    @SuppressLint("SetTextI18n")
//    void setSuccessState(String text) {
//        activity.runOnUiThread(() -> {
//            tvStatus.setText(text);
//            vIndicator.setBackgroundColor(0xFF4CAF50);
//        });
//    }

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
                    try {
                        bundleManager.clearBundleFiles();
                        refreshBundleInfo();
                        Toast.makeText(activity, "Bundle cleared", Toast.LENGTH_SHORT).show();
                    } catch (IllegalStateException e) {
                        Toast.makeText(activity, e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
