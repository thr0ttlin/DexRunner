# DexRunner

**DexRunner** is an Android runtime harness for executing external Java code compiled into **DEX payloads** - delivered as `.dexs` bundle packages built by the [DEXLab VS Code extension](https://github.com/thr0ttlin/dexlab_extension).

Designed for **proof-of-concept testing**, **Android IPC experiments**, and **security research**, where writing a full Android application for every test case would be unnecessary overhead.

---

## How It Works

DEXLab compiles your Java payload and packages it into a `.dexs` bundle - a signed ZIP archive containing DEX files and metadata. DexRunner receives, verifies, and executes that bundle directly on the target device.

```
[DEXLab Extension]  ->  .dexs bundle  ->  [DexRunner on device]
      javac + d8 + pack                  verify + load + run
```

---

## Features

- Load `.dexs` bundles manually via **file picker** or automatically via **ADB broadcast** from DEXLab
- **HMAC-SHA256 bundle signature verification** - confirms the bundle originates from your DEXLab workspace
- Entry class and method read from `config.json` inside the bundle - no manual configuration needed
- **In-app log screen** - full run log visible inside the app, no developer options or logcat required
  - Colour-coded by level: grey (D), teal (I), amber (W), red (E), purple (P - payload)
  - **Payload output filter** - toggle to show only `System.out` / `System.err` from the payload
  - Copy entire log to clipboard, clear with one tap
- **Verbose logging toggle** - controls detail level; in-app log always captures everything regardless
- Dark and light theme (follows system preference)
- Visual status indicator: idle / ready / running / success / error
- Supports payload method signatures:
  - `public static void method(Context ctx)`
  - `public void method(Context ctx)`
  - `public void method()`

---

## In-App Log

The **View Log** button on the main screen opens a live log of all DexRunner activity - bundle loading, signature verification, class resolution, execution steps, and any output printed by the payload via `System.out` or `System.err`.

No developer options, no ADB, no logcat needed - works on any device.

### Payload output in the log

Anything the payload prints to standard output appears automatically as a purple **P** entry:

```java
// In your payload - no imports needed, just standard Java
System.out.println("target SDK: " + ctx.getApplicationInfo().targetSdkVersion);
System.out.println("package: " + ctx.getPackageName());
```

### Filter toggle

The **Payload output only** switch at the top of the log screen hides all DexRunner internal messages and shows only what the payload printed - useful when the payload itself produces diagnostic output.

---

## .dexs Bundle Format

A `.dexs` file is a ZIP archive produced by DEXLab:

```
payload.dexs  (ZIP)
├── config.json       ← metadata + HMAC-SHA256 signature
├── classes.dex
└── classes2.dex      ← optional, multidex
```

`config.json` fields:

| Field        | Description                                         |
|--------------|-----------------------------------------------------|
| `version`    | Bundle format version                               |
| `namePOC`    | Readable name shown in DexRunner UI                 |
| `authorPOC`  | Readable author shown in DexRunner UI               |
| `entryFile`  | Primary DEX filename                                |
| `entryPoint` | Fully qualified class name (e.g. `payload.Payload`) |
| `method`     | Method name to invoke (e.g. `run`)                  |
| `classes`    | Total class count across all DEX files              |
| `dexes`      | Number of DEX files in the bundle                   |
| `date`       | ISO 8601 pack timestamp                             |
| `signature`  | HMAC-SHA256 over the other fields                   |

---

## Remote Control via ADB Broadcast

DexRunner accepts broadcast commands from the DEXLab extension or manually via `adb shell`.

Bundles must be pushed to the app's own external directory - no storage permission required on any Android version:

```
/storage/emulated/0/Android/data/com.thr0ttlin.dexrunner/files/DEXLab/
```

### Provision signing secret (once per workspace)

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.SET_SECRET \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es secret <bundleSecret from dexlab.config.json>
```

### Load bundle

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.LOAD_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es bundle_path /storage/emulated/0/Android/data/com.thr0ttlin.dexrunner/files/DEXLab/payload.dexs \
  --es signature <hmac-sha256-hex>
```

### Run payload

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.RUN_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es bundle_path /storage/emulated/0/Android/data/com.thr0ttlin.dexrunner/files/DEXLab/payload.dexs \
  --es signature <hmac-sha256-hex>
```

`bundle_path` and `signature` are optional for `RUN_BUNDLE` - if omitted, the last loaded bundle is used.

---

## Bundle Signature Verification

The HMAC-SHA256 secret is stored in `SharedPreferences` and must match `bundleSecret` in `dexlab.config.json`. Provision it once with `SET_SECRET` after installing or updating the app.

If no secret is stored, signature checking is skipped and the bundle loads with an "unverified" indicator (grey dot) in the UI. A green dot confirms a valid signature.

---

## Example Payload

```java
package payload;

import android.content.Context;
import android.widget.Toast;

public class Payload {
    public static void run(Context ctx) {
        System.out.println("Hello from payload - visible in DexRunner log");
        Toast.makeText(ctx, "Hello from DEX", Toast.LENGTH_LONG).show();
    }
}
```

Build and deploy with DEXLab: **Build -> Bundle -> Deploy -> Run**.

---

## Requirements

- Android 5.0+ (API 21)
- ADB access for remote control via DEXLab (not required for manual file picker usage)

---

## Disclaimer

DexRunner dynamically executes external code at runtime.  
Intended **only for testing and research purposes** on devices and environments you own and control.