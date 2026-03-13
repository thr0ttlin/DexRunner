package com.thr0ttlin.dexrunner;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import dalvik.system.DexClassLoader;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;

public class MainActivity extends Activity {

    private static final int REQ_PICK_DEX = 1001;
    private static final int REQ_PICK_JSON = 1002;

    private Uri chosenDexUri;
    private Uri chosenJsonUri;

    private TextView tvStatus;
    private View vIndicator;
    private TextView tvChosenFiles;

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

        btnChooseDex.setOnClickListener(v -> pickDexFile());
        btnChooseJson.setOnClickListener(v -> pickJsonFile());
        btnRun.setOnClickListener(v -> runPlugin());

        setIdleState();
    }

    private void clearDex() {
        try{
            for (File f : getCodeCacheDir().listFiles()) {
                if (f.getName().startsWith("payload")) {
                    f.delete();
                }
            }
            for (File f : getFilesDir().listFiles()) {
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        if (requestCode == REQ_PICK_DEX) {
            chosenDexUri = uri;
            tvChosenFiles.setText("Chosen DEX: " + uri.getLastPathSegment());
            setInfoState("DEX chosen");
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

    private void runPlugin() {
        setInfoState("Running...");
        if (chosenDexUri == null) {
            setErrorState("No DEX selected");
            return;
        }

        try {
            clearDex();

            // copy dex to internal file
//            File dexFile = new File(getFilesDir(), "payload.dex");
            File dexFile = new File(getCodeCacheDir(), "payload.dex");
            copyUriToFile(chosenDexUri, dexFile);


//            dexFile.setWritable(false);
//            dexFile.setReadable(true);
            dexFile.setReadOnly(); // for android 8+ dex most be read-only

            // if JSON was not chosen, we keep default config
            if (chosenJsonUri != null) {
                try { parseJsonConfig(chosenJsonUri); } catch (Exception e) { /* ignore */ }
            }

            // Prepare optimized dir
            File optDir = getCodeCacheDir();
            if (!optDir.exists()) optDir.mkdirs();

            DexClassLoader loader = new DexClassLoader(
                    dexFile.getAbsolutePath(),
                    optDir.getAbsolutePath(),
                    null,
                    getClassLoader()
            );

            Class<?> clazz = loader.loadClass(config.className);

            // try static method with Context param
            try {
                Method m = clazz.getMethod(config.methodName, android.content.Context.class);
                m.invoke(null, this);
                setSuccessState("Executed static method");
                return;
            } catch (NoSuchMethodException ignored) {}

            // try instance method with Context param
            try {
                Object inst = clazz.newInstance();
                Method m = clazz.getMethod(config.methodName, android.content.Context.class);
                m.invoke(inst, this);
                setSuccessState("Executed instance method(Context)");
                return;
            } catch (NoSuchMethodException ignored) {}

            // try no-arg instance method
            try {
                Object inst = clazz.newInstance();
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

    private void copyUriToFile(Uri uri, File target) throws Exception {
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) throw new Exception("cannot open input");
        FileOutputStream fos = new FileOutputStream(target);
        byte[] buf = new byte[8192];
        int r;
        while ((r = is.read(buf)) > 0) fos.write(buf, 0, r);
        fos.flush(); fos.close(); is.close();
    }

    private void setIdleState() {
        runOnUiThread(() -> {
            tvStatus.setText("Status: idle");
            vIndicator.setBackgroundColor(0xFFFFFF00); // yellow
        });
    }

    private void setInfoState(String text) {
        runOnUiThread(() -> {
            tvStatus.setText("Status: " + text);
            vIndicator.setBackgroundColor(0xFFFFFF00); // yellow
        });
    }

    private void setSuccessState(String text) {
        runOnUiThread(() -> {
            tvStatus.setText("Success: " + text);
            vIndicator.setBackgroundColor(0xFF00FF00); // green
            Toast.makeText(this, "Plugin executed OK", Toast.LENGTH_SHORT).show();
        });
    }

    private void setErrorState(String text) {
        runOnUiThread(() -> {
            tvStatus.setText("Error: " + text);
            vIndicator.setBackgroundColor(0xFFFF0000); // red
            Toast.makeText(this, text, Toast.LENGTH_LONG).show();
        });
    }
}