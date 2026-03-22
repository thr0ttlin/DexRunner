package com.thr0ttlin.dexrunner;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import dalvik.system.DexClassLoader;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.Objects;

public class MainActivity extends Activity {

    private static final int REQ_PICK_DEX = 1001;
    private static final int REQ_PICK_JSON = 1002;

    private Uri chosenJsonUri;
    private TextView tvStatus;
    private View vIndicator;
    private TextView tvChosenFiles;
    private DexManager dexManager;
    private RunnerConfig config = new RunnerConfig();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tvStatus);
        vIndicator = findViewById(R.id.vIndicator);
        tvChosenFiles = findViewById(R.id.tvChosenFiles);

        Button btnChooseDex = findViewById(R.id.btnChooseDex);
        Button btnChooseJson = findViewById(R.id.btnChooseJson);
        Button btnRun = findViewById(R.id.btnRun);

        LinearLayout llDexList = findViewById(R.id.llDexList);
        Button btnClearCache = findViewById(R.id.btnClearCache);

        btnClearCache.setOnClickListener(v -> {
            // prompt confirm
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Clear DEX cache")
                    .setMessage("Delete loaded DEX files and clear cache?")
                    .setPositiveButton("Yes", (d, w) -> {
                        dexManager.clearAll();
                        llDexList.removeAllViews();
                        setInfoState("Cache cleared");
                    })
                    .setNegativeButton("No", null)
                    .show();
        });

        dexManager = new DexManager(this);

        btnChooseDex.setOnClickListener(v -> pickDexFile());
        btnChooseJson.setOnClickListener(v -> pickJsonFile());
        btnRun.setOnClickListener(v -> runPayload());

        setIdleState();
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    private void addDexChip(DexManager.DexEntry entry) {
        LinearLayout ll = findViewById(R.id.llDexList);
        Button chip = new Button(this);
        chip.setText(entry.displayName);
        chip.setAllCaps(false);
        chip.setMinHeight(0);
        chip.setPadding(24, 12, 24, 12);
        // rounded background (simple)
        chip.setBackground(getResources().getDrawable(android.R.drawable.btn_default, null));
        chip.setOnClickListener(v -> {
            // show details dialog
            String info = "File: " + entry.file.getAbsolutePath() +
                    "\nClasses: " + entry.classCount;
            new android.app.AlertDialog.Builder(this)
                    .setTitle(entry.displayName)
                    .setMessage(info)
                    .setPositiveButton("OK", null)
                    .show();
        });
        ll.addView(chip);
    }
    private void handleAddedDex(Uri uri) {
        try {
            // optional: persist permission so app can reopen uri later
            final int takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
            try {
                getContentResolver().takePersistableUriPermission(uri, takeFlags);
            } catch (Exception ignored) {}

            // ask DexManager to copy and register file
            DexManager.DexEntry entry = dexManager.addDexFromUri(uri, uri.getLastPathSegment());
            addDexChip(entry);
        } catch (Exception ex) {
            ex.printStackTrace();
            setErrorState("Add DEX error: " + ex.getMessage());
        }
    }

    private void clearDex() {
        try{
            for (File f : Objects.requireNonNull(getCodeCacheDir().listFiles())) {
                if (f.getName().startsWith("payload")) {
                    f.delete();
                }
            }
            for (File f : Objects.requireNonNull(getFilesDir().listFiles())) {
                if (f.getName().startsWith("payload")) {
                    f.delete();
                }
            }
        } catch (Exception ex) {
            ex.printStackTrace();
            setErrorState("Execution error: " + ex.getMessage());
        }

    }
    private void pickDexFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); // for multiple file selection
        String[] mimeTypes = {"application/octet-stream", "application/java-archive", "application/zip", "*/*"};
        i.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
        startActivityForResult(i, REQ_PICK_DEX);
    }

    private void pickJsonFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        startActivityForResult(i, REQ_PICK_JSON);
    }

    @SuppressLint("SetTextI18n") // disable concat warning
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        if (requestCode == REQ_PICK_DEX) {
            // handle multiple selection
            if (data.getClipData() != null) {
                int count = data.getClipData().getItemCount();
                for (int n = 0; n < count; n++) {
                    Uri u = data.getClipData().getItemAt(n).getUri();
                    handleAddedDex(u);
                }
            } else {
                handleAddedDex(uri);
            }
            setInfoState("DEX(s) chosen");
        } else if (requestCode == REQ_PICK_JSON) {
            chosenJsonUri = uri;
            tvChosenFiles.setText((tvChosenFiles.getText() + "\nChosen JSON: " + uri.getLastPathSegment()));
            // try parse configuration now
            try {
                parseJsonConfig(uri);
                setInfoState("JSON parsed");
            } catch (Exception ex) {
                ex.printStackTrace();
                setErrorState("JSON parse error: " + ex.getMessage());
            }
        }
    }

    private void parseJsonConfig(Uri uri) throws Exception {
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) throw new Exception("cannot open JSON");
        byte[] buf = new byte[is.available()];
        int read = is.read(buf);
        is.close();
        String s = new String(buf, 0, Math.max(0, read));
        JSONObject o = new JSONObject(s);
        RunnerConfig c = new RunnerConfig();
        if (o.has("className")) c.className = o.getString("className");
        if (o.has("methodName")) c.methodName = o.getString("methodName");
        this.config = c;
    }

    private void runPayload() {
        setInfoState("Running...");
        if (dexManager.getEntries().isEmpty()) {
            // prompt: nothing loaded
            new android.app.AlertDialog.Builder(this)
                    .setTitle("No DEX loaded")
                    .setMessage("No dex files loaded. Load now or clear cache?")
                    .setPositiveButton("Load", (d,w) -> pickDexFile())
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }

        try {
            if (chosenJsonUri != null) {
                try {
                    parseJsonConfig(chosenJsonUri);
                } catch (Exception ignored) {}
            }

            DexClassLoader loader = dexManager.buildUnifiedLoader();
            Class<?> clazz = loader.loadClass(config.className);

            try {
                Method m = clazz.getMethod(config.methodName, android.content.Context.class);
                m.invoke(null, this);
                setSuccessState("Executed static method");
                return;
            } catch (NoSuchMethodException ignored) {}

            try {
                Object inst = clazz.getDeclaredConstructor().newInstance();
                Method m = clazz.getMethod(config.methodName, android.content.Context.class);
                m.invoke(inst, this);
                setSuccessState("Executed instance method(Context)");
                return;
            } catch (NoSuchMethodException ignored) {}

            try {
                Object inst = clazz.getDeclaredConstructor().newInstance();
                Method m = clazz.getMethod(config.methodName);
                m.invoke(inst);
                setSuccessState("Executed instance method()");
                return;
            } catch (NoSuchMethodException ignored) {}

            setErrorState("Method not found with expected signatures");

        } catch (Exception ex) {
            ex.printStackTrace();
            setErrorState("Execution error: " + ex.getMessage());
        }
    }

    @SuppressLint("SetTextI18n")
    private void setIdleState() {
        runOnUiThread(() -> {
            tvStatus.setText("Status: idle");
            vIndicator.setBackgroundColor(0xFFFFFF00); // yellow
        });
    }

    @SuppressLint("SetTextI18n")
    private void setInfoState(String text) {
        runOnUiThread(() -> {
            tvStatus.setText("Status: " + text);
            vIndicator.setBackgroundColor(0xFFFFFF00); // yellow
        });
    }

    @SuppressLint("SetTextI18n")
    private void setSuccessState(String text) {
        runOnUiThread(() -> {
            tvStatus.setText("Success: " + text);
            vIndicator.setBackgroundColor(0xFF00FF00); // green
            Toast.makeText(this, "Payload executed!", Toast.LENGTH_SHORT).show();
        });
    }

    @SuppressLint("SetTextI18n")
    private void setErrorState(String text) {
        runOnUiThread(() -> {
            tvStatus.setText("Error: " + text);
            vIndicator.setBackgroundColor(0xFFFF0000); // red
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        });
    }
}