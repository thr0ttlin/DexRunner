# DexRunner

**DexRunner** is an Android runtime harness for executing external Java code compiled into **DEX payloads** - delivered as `.dexs` bundle packages built by the [DEXLab VS Code extension](https://github.com/thr0ttlin/dexlab_extension).

It is designed for **proof-of-concept testing**, **Android IPC experiments**, and **security research**, where writing a full Android application for every test case would be unnecessary overhead.

---

## How It Works

DEXLab (VS Code extension) compiles your Java payload and packages it into a `.dexs` bundle - a signed ZIP archive containing DEX files and metadata. DexRunner receives, verifies, and executes that bundle directly on the target device.

```
[DEXLab Extension]  →  .dexs bundle  →  [DexRunner on device]
      javac + d8 + pack                  verify + load + run
```

---

## Features

- Load `.dexs` bundles manually via file picker **or** automatically via ADB broadcast from DEXLab
- **HMAC-SHA256 bundle signature verification** - confirms the bundle originates from your DEXLab workspace
- Reads entry class and method from `config.json` inside the bundle - no manual JSON config needed
- **Verbose logging toggle** - detailed `logcat` output under the `DexRunner` tag when enabled; minimal output when disabled
- Dark and light theme support (follows system preference)
- Visual status indicator: idle / ready / running / success / error
- Supports payload method signatures:
  - `public static void method(Context ctx)`
  - `public void method(Context ctx)`
  - `public void method()`

---

## .dexs Bundle Format

A `.dexs` file is a ZIP archive produced by DEXLab with the following structure:

```
payload.dexs  (ZIP)
├── config.json       ← metadata + HMAC-SHA256 signature
├── classes.dex
└── classes2.dex      ← optional, if multidex
```

`config.json` fields:

| Field        | Description                                      |
|------------- |--------------------------------------------------|
| `version`    | Bundle format version                            |
| `namePOC`    | Human-readable name of the POC                   |
| `entryFile`  | Primary DEX file name                            |
| `entryPoint` | Fully qualified class name (e.g. `payload.Payload`) |
| `method`     | Method name to invoke (e.g. `run`)               |
| `classes`    | Total class count across all DEX files           |
| `dexes`      | Number of DEX files in the bundle                |
| `date`       | ISO 8601 pack timestamp                          |
| `signature`  | HMAC-SHA256 hex over the other fields            |

---

## Remote Control via ADB Broadcast

DexRunner accepts two broadcast commands from the DEXLab extension (or manually via `adb shell`):

### Load bundle

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.LOAD_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es bundle_path /sdcard/DEXLab/payload.dexs \
  --es signature <hmac-sha256-hex>
```

### Run payload

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.RUN_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es bundle_path /sdcard/DEXLab/payload.dexs \
  --es signature <hmac-sha256-hex>
```

`bundle_path` and `signature` are optional for `RUN_BUNDLE` - if omitted, the last loaded bundle is used.

---

## Bundle Signature Verification

The HMAC-SHA256 secret is stored in the DexRunner app's `SharedPreferences` under the key `bundle_secret`. It must match the `bundleSecret` value in your `dexlab.config.json`.

To provision the secret on first use, send:

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.SET_SECRET \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es secret <your-bundle-secret>
```

If no secret is stored, signature checking is skipped and the bundle loads with an "unverified" indicator in the UI.

---

## Example Payload

```java
package payload;

import android.content.Context;
import android.widget.Toast;

public class Payload {
    public static void run(Context ctx) {
        Toast.makeText(ctx, "Hello from DEX", Toast.LENGTH_LONG).show();
    }
}
```

Build and deploy with DEXLab: **Build -to-> Bundle -to-> Deploy -to-> Run**.

---

## Logging

Enable **Verbose Logging** in the app UI to get detailed output in logcat:

```bash
adb logcat -s DexRunner
```

When disabled, only critical errors are logged.

---

## Requirements

- Android 5.0+ (API 21)
- ADB access to the device (for remote control via DEXLab)

---

## Disclaimer

DexRunner dynamically executes external code at runtime.  
This project is intended **only for testing and research purposes** on devices and environments you own and control.