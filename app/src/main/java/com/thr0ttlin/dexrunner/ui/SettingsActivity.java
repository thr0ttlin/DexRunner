package com.thr0ttlin.dexrunner.ui;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.cardview.widget.CardView;
import androidx.core.app.NotificationManagerCompat;

import com.thr0ttlin.dexrunner.DexRunnerApp;
import com.thr0ttlin.dexrunner.R;
import com.thr0ttlin.dexrunner.bundle.BundleManager;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/** Settings and trusted-signer management. */
public class SettingsActivity extends AppCompatActivity {
    private DexRunnerApp app;
    private TextView tvBatteryStatus;
    private TextView tvNotificationsStatus;
    private LinearLayout trustedSignersContainer;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        app = (DexRunnerApp) getApplication();

        findViewById(R.id.btnSettingsBack).setOnClickListener(v -> finish());

        tvBatteryStatus = findViewById(R.id.tvBatteryStatus);
        tvNotificationsStatus = findViewById(R.id.tvNotificationsStatus);
        findViewById(R.id.rowBatteryExemption).setOnClickListener(v -> openBatteryOptimizationSettings());
        findViewById(R.id.rowNotificationsPermission).setOnClickListener(v -> openNotificationSettings());

        SwitchCompat verboseSwitch = findViewById(R.id.swVerboseDiagnostics);
        verboseSwitch.setChecked(app.isVerbose());
        verboseSwitch.setOnCheckedChangeListener((button, checked) -> app.setVerbose(checked));

        trustedSignersContainer = findViewById(R.id.trustedSignersContainer);
        refreshPermissionStatuses();
        refreshTrustedSigners();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionStatuses();
        refreshTrustedSigners();
    }

    private void refreshPermissionStatuses() {
        boolean batteryAllowed = isBatteryOptimizationExempt();
        setStatus(tvBatteryStatus, batteryAllowed ? "Allowed" : "Required", batteryAllowed);

        boolean notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled();
        setStatus(tvNotificationsStatus, notificationsAllowed ? "Allowed" : "Not allowed", notificationsAllowed);
    }

    private void setStatus(TextView view, String text, boolean allowed) {
        view.setText(text);
        view.setTextColor(allowed ? 0xFF388E3C : 0xFFE0A000);
    }

    private boolean isBatteryOptimizationExempt() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
        return manager != null && manager.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void openBatteryOptimizationSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            Toast.makeText(this, "Battery optimization exemption is not required on this Android version", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent intent;
        if (isBatteryOptimizationExempt()) {
            // Still open the system battery optimization page when already allowed.
            intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        } else {
            intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
        }
        startSettingsIntent(intent, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    private void openNotificationSettings() {
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        } else {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
        }
        startSettingsIntent(intent, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    private void startSettingsIntent(Intent primary, Intent fallback) {
        try {
            startActivity(primary);
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                startActivity(fallback);
            } catch (ActivityNotFoundException | SecurityException fallbackError) {
                Toast.makeText(this, "System settings are unavailable", Toast.LENGTH_LONG).show();
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private void refreshTrustedSigners() {
        trustedSignersContainer.removeAllViews();
        List<BundleManager.TrustedSignerInfo> signers = app.getBundleManager().getTrustedSigners();
        if (signers.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No trusted signers yet");
            empty.setTextSize(14);
            empty.setTextColor(resolveThemeColor(android.R.attr.textColorSecondary, 0xFF777777));
            empty.setPadding(dp(4), dp(10), dp(4), dp(10));
            trustedSignersContainer.addView(empty);
            return;
        }

        for (BundleManager.TrustedSignerInfo signer : signers) { trustedSignersContainer.addView(createSignerRow(signer)); }
    }

    private View createSignerRow(BundleManager.TrustedSignerInfo signer) {
        CardView card = new CardView(this);
        card.setRadius(dp(10));
        card.setCardElevation(dp(1));
        card.setUseCompatPadding(true);
        int surfaceColor = resolveThemeColor(com.google.android.material.R.attr.colorSurface, 0xFFFFFFFF);
        card.setCardBackgroundColor(surfaceColor);

        // The action buttons sit behind the row. The row itself slides left to reveal them.
        android.widget.FrameLayout swipeContainer = new android.widget.FrameLayout(this);
        swipeContainer.setClipChildren(true);
        swipeContainer.setClipToPadding(true);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(android.view.Gravity.CENTER);

        ImageButton cancel = actionButton(R.drawable.ic_close, "Cancel signer removal");
        ImageButton confirm = actionButton(R.drawable.ic_check, "Confirm signer removal");
        actions.addView(cancel, new LinearLayout.LayoutParams(dp(42), dp(42)));
        actions.addView(confirm, new LinearLayout.LayoutParams(dp(42), dp(42)));
        android.widget.FrameLayout.LayoutParams actionsParams = new android.widget.FrameLayout.LayoutParams(
                dp(84), android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        swipeContainer.addView(actions, actionsParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(8), dp(12));
        row.setBackgroundColor(surfaceColor);
        row.setClickable(true);

        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setGravity(android.view.Gravity.CENTER_VERTICAL);
        details.setContentDescription("Signer details. Swipe left to show removal actions");

        TextView name = new TextView(this);
        name.setText(signer.signerName);
        name.setTextSize(16);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setTextColor(resolveThemeColor(com.google.android.material.R.attr.colorOnSurface, 0xFF222222));

        TextView id = new TextView(this);
        id.setText(signer.signerId);
        id.setTextSize(11);
        id.setTypeface(Typeface.MONOSPACE);
        id.setTextColor(resolveThemeColor(android.R.attr.textColorSecondary, 0xFF777777));
        id.setPadding(0, dp(4), 0, dp(4));

        TextView added = new TextView(this);
        added.setText(signer.addedAt > 0
                ? "Added: " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(signer.addedAt))
                : "Added: date unavailable (existing signer)");
        added.setTextSize(12);
        added.setTextColor(resolveThemeColor(android.R.attr.textColorSecondary, 0xFF777777));

        details.addView(name);
        details.addView(id);
        details.addView(added);
        row.addView(details, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        swipeContainer.addView(row, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        card.addView(swipeContainer);

        cancel.setOnClickListener(v -> animateSignerRow(row, 0f));
        confirm.setOnClickListener(v -> removeSigner(signer));
        attachSwipeToReveal(row);

        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        card.setLayoutParams(cardParams);
        return card;
    }

    private ImageButton actionButton(int icon, String description) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setBackgroundResource(android.R.drawable.list_selector_background);
        button.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        button.setImageTintList(ColorStateList.valueOf(description.startsWith("Confirm") ? 0xFF388E3C : 0xFFB05A5A));
        return button;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void attachSwipeToReveal(View target) {
        final float[] downX = new float[1];
        final float[] downY = new float[1];
        final float[] startTranslation = new float[1];
        final boolean[] horizontalSwipe = new boolean[1];
        final int actionWidth = dp(84);
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        target.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX[0] = event.getRawX();
                    downY[0] = event.getRawY();
                    startTranslation[0] = view.getTranslationX();
                    horizontalSwipe[0] = false;
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    float deltaX = event.getRawX() - downX[0];
                    float deltaY = event.getRawY() - downY[0];
                    if (!horizontalSwipe[0]) {
                        if (Math.abs(deltaX) > touchSlop && Math.abs(deltaX) > Math.abs(deltaY)) {
                            horizontalSwipe[0] = true;
                            view.getParent().requestDisallowInterceptTouchEvent(true);
                        } else {
                            // Leave vertical gestures to the surrounding settings scroll view.
                            return true;
                        }
                    }
                    float translation = Math.max(-actionWidth,
                            Math.min(0f, startTranslation[0] + deltaX));
                    view.setTranslationX(translation);
                    return true;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (horizontalSwipe[0]) {
                        float targetTranslation = view.getTranslationX() <= -actionWidth / 2f ? -actionWidth : 0f;
                        animateSignerRow(view, targetTranslation);
                    }
                    view.getParent().requestDisallowInterceptTouchEvent(false);
                    return true;

                default:
                    return true;
            }
        });
    }

    private void animateSignerRow(View row, float translationX) {
        row.animate().translationX(translationX).setDuration(180L).start();
    }

    private void removeSigner(BundleManager.TrustedSignerInfo signer) {
        try {
            app.getBundleManager().removeTrustedSigner(signer.signerId);
            app.notifyBundleChanged();
            refreshTrustedSigners();
            Toast.makeText(this, "Trusted signer removed. Future bundles will require verification.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int resolveThemeColor(int attribute, int fallback) {
        android.content.res.TypedArray values = obtainStyledAttributes(new int[]{attribute});
        try {
            ColorStateList colors = values.getColorStateList(0);
            return colors != null ? colors.getDefaultColor() : values.getColor(0, fallback);
        } finally {
            values.recycle();
        }
    }
}
