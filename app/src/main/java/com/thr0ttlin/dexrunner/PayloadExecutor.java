package com.thr0ttlin.dexrunner;

import android.content.Context;
import android.util.Log;

import com.thr0ttlin.dexrunner.logger.LogStore;

import dalvik.system.DexClassLoader;

import java.io.File;
import java.lang.reflect.Method;

/**
 * Loads DEX files from a BundleInfo and invokes the entry-point method.
 * <p>
 * Tries, in order:
 *   1. static  void method(Context)
 *   2. instance void method(Context)
 *   3. instance void method()
 * <p>
 * All output from the payload's System.out / System.err is captured by
 * LogStore's stream interception and appears in the in-app log as purple entries.
 */
public class PayloadExecutor {

    private static final String TAG = "PayloadExec";

    public static void execute(Context ctx, BundleManager.BundleInfo bundle, boolean verbose)
            throws Exception {

        if (bundle.dexFiles.isEmpty()) throw new Exception("No DEX files in bundle");

        StringBuilder path = new StringBuilder();
        for (File f : bundle.dexFiles) {
            if (path.length() > 0) path.append(':');
            path.append(f.getAbsolutePath());
        }

        File optDir = ctx.getCodeCacheDir();
        DexClassLoader loader = new DexClassLoader(
                path.toString(),
                optDir.getAbsolutePath(),
                null,
                ctx.getClassLoader()
        );

        String className  = bundle.meta.entryPoint;
        String methodName = bundle.meta.method;

        LogStore.get().i(TAG, "Loading class: " + className);
        Class<?> clazz = loader.loadClass(className);

        LogStore.get().i(TAG, "Invoking: " + className + "." + methodName + "()");

        // --- attempt 1: static method(Context) ---
        try {
            Method m = clazz.getMethod(methodName, Context.class);
            LogStore.get().d(TAG, "Found static " + methodName + "(Context)");
            m.invoke(null, ctx);
            LogStore.get().i(TAG, "Done (static/Context)");
            return;
        } catch (NoSuchMethodException ignored) {}

        // --- attempt 2: instance method(Context) ---
        try {
            Object inst = clazz.getDeclaredConstructor().newInstance();
            Method m    = clazz.getMethod(methodName, Context.class);
            LogStore.get().d(TAG, "Found instance " + methodName + "(Context)");
            m.invoke(inst, ctx);
            LogStore.get().i(TAG, "Done (instance/Context)");
            return;
        } catch (NoSuchMethodException ignored) {}

        // --- attempt 3: instance method() ---
        try {
            Object inst = clazz.getDeclaredConstructor().newInstance();
            Method m    = clazz.getMethod(methodName);
            LogStore.get().d(TAG, "Found instance " + methodName + "()");
            m.invoke(inst);
            LogStore.get().i(TAG, "Done (instance/no-args)");
            return;
        } catch (NoSuchMethodException ignored) {}

        throw new Exception("Method '" + methodName + "' not found in " + className
                + " with expected signatures");
    }
}