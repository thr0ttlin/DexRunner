package com.thr0ttlin.dexrunner;

import android.content.Context;
import android.util.Log;

import dalvik.system.DexClassLoader;

import java.io.File;
import java.lang.reflect.Method;

/**
 * Loads DEX files from a BundleInfo and invokes the entry-point method.
 *
 * Tries, in order:
 *   1. static  void method(Context)
 *   2. instance void method(Context)
 *   3. instance void method()
 */
public class PayloadExecutor {

    private static final String TAG = MainActivity.TAG;

    public static void execute(Context ctx, BundleManager.BundleInfo bundle, boolean verbose)
            throws Exception {

        if (bundle.dexFiles.isEmpty()) throw new Exception("No DEX files in bundle");

        // Build colon-separated dex path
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

        if (verbose) Log.d(TAG, "Loading class: " + className);
        Class<?> clazz = loader.loadClass(className);

        // --- attempt 1: static method(Context) ---
        try {
            Method m = clazz.getMethod(methodName, Context.class);
            if (verbose) Log.d(TAG, "Invoking static " + methodName + "(Context)");
            m.invoke(null, ctx);
            return;
        } catch (NoSuchMethodException ignored) {}

        // --- attempt 2: instance method(Context) ---
        try {
            Object inst = clazz.getDeclaredConstructor().newInstance();
            Method m    = clazz.getMethod(methodName, Context.class);
            if (verbose) Log.d(TAG, "Invoking instance " + methodName + "(Context)");
            m.invoke(inst, ctx);
            return;
        } catch (NoSuchMethodException ignored) {}

        // --- attempt 3: instance method() ---
        try {
            Object inst = clazz.getDeclaredConstructor().newInstance();
            Method m    = clazz.getMethod(methodName);
            if (verbose) Log.d(TAG, "Invoking instance " + methodName + "()");
            m.invoke(inst);
            return;
        } catch (NoSuchMethodException ignored) {}

        throw new Exception("Method '" + methodName + "' not found in " + className
                + " with expected signatures");
    }
}