package com.thr0ttlin.dexrunner;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import java.util.List;

public class LogActivity extends AppCompatActivity {

    private static final String TAG = MainActivity.TAG;

    private TextView   tvLog;
    private ScrollView scrollView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // colour palette — works on both dark and light backgrounds
    private static final int COL_DEBUG = 0xFF9E9E9E;  // grey
    private static final int COL_INFO  = 0xFF80CBC4;  // teal
    private static final int COL_WARN  = 0xFFFFCC80;  // amber
    private static final int COL_ERROR = 0xFFEF9A9A;  // red

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_log);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Run Log");
        }

        tvLog      = findViewById(R.id.tvLog);
        scrollView = findViewById(R.id.scrollView);

        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextSize(11f);

        // Render existing buffer immediately
        renderAll();

        // Then live-append new entries
        LogStore.get().setListener(entry -> mainHandler.post(() -> appendEntry(entry)));
    }

    @Override
    protected void onDestroy() {
        LogStore.get().removeListener();
        super.onDestroy();
    }

    // ── options menu ──────────────────────────────────────────────────────

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "Clear").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, 2, 0, "Copy all").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home:
                finish();
                return true;
            case 1: // Clear
                LogStore.get().clear();
                tvLog.setText("");
                return true;
            case 2: // Copy all
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("DexRunner log", tvLog.getText()));
                Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ── rendering ─────────────────────────────────────────────────────────

    private void renderAll() {
        tvLog.setText("");
        List<LogStore.Entry> entries = LogStore.get().snapshot();
        for (LogStore.Entry e : entries) appendEntry(e);
    }

    @SuppressLint("SetTextI18n")
    private void appendEntry(LogStore.Entry entry) {
        String line = entry.formatted() + "\n";
        SpannableString span = new SpannableString(line);
        int color = colorFor(entry.level);
        span.setSpan(new ForegroundColorSpan(color), 0, line.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tvLog.append(span);
        // Auto-scroll to bottom
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private static int colorFor(LogStore.Level level) {
        switch (level) {
            case INFO:  return COL_INFO;
            case WARN:  return COL_WARN;
            case ERROR: return COL_ERROR;
            default:    return COL_DEBUG;
        }
    }
}