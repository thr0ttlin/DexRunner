package com.thr0ttlin.dexrunner.logging;

import android.util.Log;
import android.os.Bundle;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import com.thr0ttlin.dexrunner.ipc.PayloadBridgeService;

import java.io.OutputStream;
import java.io.PrintStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * In-process ring-buffer log, visible inside the app UI without logcat.
 * <p>
 * System.out / System.err printed by the payload are captured automatically.
 */
public class LogStore {
    public enum Level { DEBUG, INFO, WARN, ERROR, PAYLOAD, PAYLOAD_ERROR }
    public static class Entry {
        public final long   timestamp;
        public final Level  level;
        public final String tag;
        public final String message;

        Entry(Level level, String tag, String message) {
            this.timestamp = System.currentTimeMillis();
            this.level     = level;
            this.tag       = tag;
            this.message   = message;
        }

        public String formatted() {
            String time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date(timestamp));
            String l;
            switch (level) {
                case DEBUG:         l = "D"; break;
                case INFO:          l = "I"; break;
                case WARN:          l = "W"; break;
                case ERROR:         l = "E"; break;
                case PAYLOAD:       l = "P"; break;
                case PAYLOAD_ERROR: l = "R"; break;
                default:            l = "?";
            }
            return time + " " + l + "/" + tag + ": " + message;
        }
    }

    public interface Listener { void onNewEntry(Entry entry); }

    // ── singleton ─────────────────────────────────────────────────────────

    private static final LogStore INSTANCE = new LogStore();
    public  static LogStore get() { return INSTANCE; }

    private static final int MAX = 500;
    private final ArrayDeque<Entry> buffer = new ArrayDeque<>(MAX);
    private Listener listener;
    private volatile Messenger remoteMessenger;
    private volatile boolean verboseDiagnostics = true;

    private LogStore() { interceptStreams(); }

    // ── public write API (for DexRunner internals) ────────────────────────

    public synchronized void d(String tag, String msg) {
        if (!verboseDiagnostics) return;
        add(Level.DEBUG, tag, msg);
        Log.d(tag, msg);
    }

    public void setVerboseDiagnostics(boolean enabled) { verboseDiagnostics = enabled; }
    // public boolean isVerboseDiagnostics() { return verboseDiagnostics; }
    public synchronized void i(String tag, String msg)              { add(Level.INFO,    tag, msg); Log.i(tag, msg); }
    public synchronized void w(String tag, String msg)              { add(Level.WARN,    tag, msg); Log.w(tag, msg); }
    public synchronized void e(String tag, String msg)              { add(Level.ERROR,   tag, msg); Log.e(tag, msg); }
    public synchronized void e(String tag, String msg, Throwable t) { add(Level.ERROR, tag, msg + "\n" + Log.getStackTraceString(t)); Log.e(tag, msg, t); }

    // ── public static API callable from payload via reflection ─────────────
    //
    // From payload DEX code:
    //   Class<?> ls = Class.forName("com.thr0ttlin.dexrunner.logging.LogStore");
    //   ls.getMethod("payload", String.class).invoke(null, "hello from payload");

//    public static void payload(String message) {
//        INSTANCE.addPayload("payload", message);
//    }
//
//    public static void payload(String tag, String message) {
//        INSTANCE.addPayload(tag, message);
//    }

//    private synchronized void addPayload(String tag, String message) {
//        add(Level.PAYLOAD, tag, message);
//        Log.i("Payload/" + tag, message);
//    }

    // ── read ──────────────────────────────────────────────────────────────

    public synchronized List<Entry> snapshot() { return new ArrayList<>(buffer); }
    public synchronized void clear() { buffer.clear(); }

    /** Configure forwarding when this LogStore belongs to the :payload process. */
    public synchronized void setRemoteMessenger(Messenger messenger) {
        remoteMessenger = messenger;
        if (messenger == null || buffer.isEmpty()) return;
        ArrayList<Entry> pending = new ArrayList<>(buffer);
        buffer.clear();
        for (int i = 0; i < pending.size(); i++) {
            Entry entry = pending.get(i);
            if (!sendRemote(messenger, entry.level, entry.tag, entry.message)) {
                for (int j = i; j < pending.size(); j++) {
                    Entry unsent = pending.get(j);
                    addLocal(unsent.level, unsent.tag, unsent.message);
                }
                remoteMessenger = null;
                break;
            }
        }
    }

    /** Append a log received from :payload to the main-process ring buffer. */
    public synchronized void appendRemote(int levelOrdinal, String tag, String message) {
        Level[] levels = Level.values();
        Level level = levelOrdinal >= 0 && levelOrdinal < levels.length ? levels[levelOrdinal] : Level.INFO;
        // The original entry has already been written to logcat by :payload.
        // Mirror it only into the main-process UI buffer to avoid duplicate logcat lines.
        addLocal(level, tag, message);
    }

    // ── listener ──────────────────────────────────────────────────────────

    public synchronized void setListener(Listener l)  { this.listener = l; }
    public synchronized void removeListener()          { this.listener = null; }

    // ── internals ─────────────────────────────────────────────────────────

    private void add(Level level, String tag, String message) {
        Messenger messenger = remoteMessenger;
        if (messenger != null && sendRemote(messenger, level, tag, message)) return;
        if (messenger != null) remoteMessenger = null;
        addLocal(level, tag, message);
    }

    private void addLocal(Level level, String tag, String message) {
        if (buffer.size() >= MAX) buffer.pollFirst();
        Entry entry = new Entry(level, tag, message);
        buffer.addLast(entry);
        if (listener != null) listener.onNewEntry(entry);
    }

    private static boolean sendRemote(Messenger messenger, Level level, String tag, String message) {
        Message out = Message.obtain(null, PayloadBridgeService.MSG_LOG);
        Bundle data = new Bundle();
        data.putInt(PayloadBridgeService.KEY_LOG_LEVEL, level.ordinal());
        data.putString(PayloadBridgeService.KEY_LOG_TAG, tag);
        data.putString(PayloadBridgeService.KEY_LOG_MESSAGE, message);
        out.setData(data);
        try { messenger.send(out); return true; }
        catch (RemoteException ignored) { return false; }
    }

    /**
     * Intercept System.out and System.err.
     * Any println() from payload code (or DexClassLoader'd classes) ends up here.
     */
    private void interceptStreams() {
        System.setOut(new PrintStream(new LogOutputStream(Level.PAYLOAD,  "stdout"), true));
        System.setErr(new PrintStream(new LogOutputStream(Level.PAYLOAD_ERROR, "stderr"), true));
    }

    private class LogOutputStream extends OutputStream {
        private final Level  level;
        private final String tag;
        private final StringBuilder line = new StringBuilder();
        LogOutputStream(Level level, String tag) { this.level = level; this.tag   = tag;}

        @Override
        public synchronized void write(int b) {
            char c = (char) b;
            if (c == '\n') { emitLine(); }
            else { line.append(c); }
        }

        @Override
        public synchronized void flush() { emitLine(); }

        private void emitLine() {
            String s = line.toString().trim(); line.setLength(0);
            if (!s.isEmpty()) {
                synchronized (LogStore.this) { add(level, tag, s); }
                Log.println(level == Level.ERROR || level == Level.PAYLOAD_ERROR ? Log.ERROR : Log.INFO, tag, s);
            }
        }
    }
}
