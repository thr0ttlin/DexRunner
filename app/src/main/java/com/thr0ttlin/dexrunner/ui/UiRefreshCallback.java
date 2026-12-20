package com.thr0ttlin.dexrunner.ui;

/**
 * Callback registered by MainActivity so that BundleManager and
 * DEXLabReceiver can trigger a UI refresh without holding a strong
 * reference to the Activity (which would leak it).
 */
public interface UiRefreshCallback {
    void onBundleChanged();
    default void onExecutionStateChanged(boolean running) {
        // Optional callback for screens with execution controls.
    }
}
