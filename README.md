# DexRunner

**DexRunner** is a simple Android test harness that allows executing external Java code compiled into a **DEX file** at runtime.

The application loads a user-selected `.dex` file from device storage and invokes a specified class and method using a configurable JSON file. This makes it useful for **proof-of-concept testing**, **Android IPC experiments**, and **security research**, where writing a full Android application for every test case would be inconvenient.

## Features

* Load and execute external **DEX payloads**
* Optional **JSON configuration** to specify class and method to invoke
* Simple UI with buttons for:

    * selecting DEX files
    * selecting JSON configuration
    * executing the payload
* Visual status indicator (idle / success / error)
* Supports methods with signatures:

    * `public static void method(Context ctx)`
    * `public void method(Context ctx)`
    * `public void method()`

## Dex-Payload configuration

DexRunner optionally reads a JSON file describing which class and method should be executed.

Example:

```json
{
  "className": "payload.Payload",
  "methodName": "run"
}
```

If no JSON file is provided, DexRunner will try to call:

```
payload.HelloFromDex.run(...)
```

## Example payload

Example payload [source](app/src/payload):

```java
package payload;

import android.content.Context;
import android.widget.Toast;

public class Payload {
    public static void run(Context ctx) {
        Toast.makeText(ctx, "Hello From Dex", Toast.LENGTH_LONG).show();
    }
}
```

Compile the class and convert it to DEX (using `javac` and `d8`), then load the resulting file in DexRunner.

## Use cases

* Android IPC and component testing
* Security research / exploit PoC execution
* Rapid prototyping without building full Android apps
* Testing code directly on target devices

## Disclaimer

DexRunner dynamically executes external code.
This project is intended **only for testing and research purposes** on devices and environments you control.
