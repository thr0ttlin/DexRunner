package com.thr0ttlin.dexrunner;

/**
 * Simple holder for parsed JSON config.
 * JSON format expected:
 * {
 *   "className": "payload.Payload",
 *   "methodName": "run"
 * }
 * methodName is expected to be a static method with signature:
 *   public static void run(android.content.Context ctx)
 */
public class RunnerConfig {
    public String className;
    public String methodName;

    public RunnerConfig() {
        className = "payload.Payload";
        methodName = "run";
    }
}