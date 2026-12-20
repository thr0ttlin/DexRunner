# DexRunner

**DexRunner** is an Android runtime harness for executing Java code compiled into DEX payloads. It works with signed or unsigned `.dexs` bundles produced by the [DEXLab VS Code extension](https://github.com/thr0ttlin/dexlab_extension).

It is intended for proof-of-concept testing, Android IPC experiments, application security assessments, and other authorized Android research where creating a separate APK for every test would be unnecessary overhead.

## How it works

```text
DEXLab Extension
    │
    │  ADB push: .dexs
    ▼
DexRunner inbox (app-specific external files)
    │
    │  LOAD_BUNDLE: parse, verify and approve
    ▼
Persistent active.dexs (private app storage)
    │
    │  RUN_BUNDLE
    ▼
PayloadExecutionService (:payload process)
    │
    └── extract DEX → DexClassLoader → invoke entry point
```

The main application process manages bundle state, signer trust, and the UI. Payload execution takes place in a separate `:payload` process. The service reports execution state and log output back to the main process.

## Features

- Load `.dexs` bundles through the in-app file picker or ADB broadcasts.
- Support for bundle format v2, including signed and unsigned bundles.
- HMAC-SHA256 verification for signed bundles and SHA-256/size validation for every DEX entry.
- First-use signer approval and persistent trusted signer records protected by Android Keystore.
- Explicit approval for each unsigned bundle; unsigned approvals are not remembered.
- Execution in a separate Android process (`:payload`) through a foreground service.
- Main-screen and notification controls for running payloads.
- Notification actions: `RUN` when a bundle is ready, `STOP` while it executes, and `EXIT` to close DexRunner and remove its task.
- In-app activity log with captured `System.out` and `System.err` output from the payload.
- Payload-output filter, copy and clear actions in the log screen.
- Verbose Diagnostics setting for internal diagnostic detail. Payload output and errors continue to be captured when it is disabled.
- Trusted signer management in Settings, including signer name/ID/date and swipe-to-remove.
- Settings shortcuts for notification permission and battery-optimization exemption.

## Payload entry point

The bundle metadata identifies the class and method to invoke. The current executor supports these public method signatures:

```java
public static void run(Context context)
public void run()
```

The instance form requires a no-argument constructor. The usual template uses the static `Context` form.

For example:

```java
package payload;

import android.content.Context;
import android.widget.Toast;

public class Payload {
    public static void run(Context context) {
        System.out.println("Package: " + context.getPackageName());
        Toast.makeText(context, "Hello from DEX", Toast.LENGTH_LONG).show();
    }
}
```

Output written to `System.out` or `System.err` is captured in DexRunner's **View Log** screen. Payload code runs in the app's execution process and receives the application context through the supported `Context` signatures.

## Bundle v2 format

A `.dexs` bundle is a ZIP archive:

```text
payload.dexs
├── config.json
├── signature.bin       # present for signed bundles; 32 raw HMAC-SHA256 bytes
├── classes.dex
├── classes2.dex        # optional
└── ...
```

The `config.json` file contains the bundle metadata and a descriptor for each DEX file. Its main fields are:

| Field | Description |
|---|---|
| `version` | Bundle format version; currently `2` |
| `namePOC` / `authorPOC` | Display name and author |
| `entryFile` | Primary DEX entry, normally `classes.dex` |
| `entryPoint` / `method` | Fully qualified entry class and method |
| `classes` / `dexCount` | Class count and number of DEX files |
| `date` | ISO 8601 build timestamp |
| `signer` | Signer ID, KDF, salt and iteration count; omitted for unsigned bundles |
| `files` | DEX filenames, uncompressed sizes and SHA-256 hashes |

The `signer` object uses `PBKDF2-HMAC-SHA256`. DEXLab derives a 32-byte key from the signing passphrase and signer salt, then calculates HMAC-SHA256 over the **exact UTF-8 bytes** of `config.json`. `signature.bin` contains the resulting 32-byte value. The signature is not passed separately through ADB.

The signer ID is derived as:

```text
sha256:hex(SHA256(UTF8("DEXLAB-SIGNER-V2\0") || salt))
```

When DexRunner first encounters a signer, it asks for the DEXLab signing passphrase. After successful verification, the derived key is encrypted with an AES-GCM key held in Android Keystore. Later bundles from that signer can be verified without asking for the passphrase again. Removing a trusted signer from Settings removes that stored trust.

Unsigned bundles still undergo DEX size and SHA-256 validation, but DexRunner asks the user to approve each unsigned bundle explicitly. That approval is not persisted.

### Bundle limits

- Up to 64 DEX files per bundle.
- Up to 64 MiB total uncompressed DEX data.
- Up to 64 MiB for the `.dexs` archive.
- `config.json` is limited to 1 MiB.

## ADB deployment and remote control

DexRunner's ADB inbox is its app-specific external files directory. On a typical primary shared-storage volume it is:

```text
/sdcard/Android/data/com.thr0ttlin.dexrunner/files/
```

The actual path is obtained from Android's `getExternalFilesDir(null)` and may differ on devices with multiple storage volumes. No broad shared-storage permission is required for this app-specific directory.

Push a bundle into the inbox:

```bash
adb push build/payload.dexs \
  /sdcard/Android/data/com.thr0ttlin.dexrunner/files/
```

Load the newest `.dexs` file in that directory:

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.LOAD_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver
```

`LOAD_BUNDLE` intentionally takes **no path, signature, or secret extras**. DexRunner selects the most recently modified `.dexs` file in its inbox, parses it, validates its contents and evaluates its trust state. It then stores the active bundle privately at `files/bundles/active.dexs` so the loaded bundle can be restored after the app process restarts.

Run the currently loaded and approved bundle:

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.RUN_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es entry_class payload.Payload \
  --es entry_method run
```

`entry_class` and `entry_method` are optional overrides. When omitted, DexRunner uses `entryPoint` and `method` from `config.json`. The bundle must already be loaded and runnable; a pending signer or unsigned-bundle decision must first be resolved in the app.

For inbox diagnostics, the extension can send:

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.DIAG \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver
```

The diagnostic details are written to the DexRunner log.

## Application controls and settings

The main screen provides actions to load a `.dexs` bundle, run the payload, view logs, and clear the loaded bundle. A loaded bundle remains available across process restarts until it is cleared or replaced.

The notification provides a quick `RUN` action for a runnable bundle. During execution it provides `STOP`, which stops the payload execution process while leaving DexRunner available. `EXIT` closes DexRunner, removes its task from Recents, and terminates the app process; it does not uninstall the app or prevent a later manual launch.

Settings include:

- **Battery optimization exemption** — opens the system setting used to allow foreground execution services to start from background broadcast commands.
- **Notifications permission** — opens the system notification settings used for execution status and notification actions.
- **Verbose Diagnostics** — enables or disables detailed internal diagnostics. Payload output and errors are still recorded.
- **Trusted Signers** — lists trusted signer names, IDs and dates, and allows a signer to be removed. Stop a running payload before removing a signer.

## Requirements

- Android 7.0+ (API 24).
- ADB access for extension-driven deployment and broadcasts. ADB is not required when loading a bundle manually through the file picker.
- For reliable background execution from broadcasts, grant the battery-optimization exemption exposed in Settings. Grant notification permission where the Android version requires it and allow DexRunner notifications in system settings.

## Disclaimer

DexRunner dynamically loads and executes external DEX code. Use it only on devices and in environments you own or are explicitly authorized to assess.
