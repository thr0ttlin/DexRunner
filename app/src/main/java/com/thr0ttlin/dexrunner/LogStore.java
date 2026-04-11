package com.thr0ttlin.dexrunner;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * In-process ring-buffer log visible inside the app UI.
 * Thread-safe. Max 500 entries — oldest are dropped automatically.
 */
public class LogStore {

    public enum Level { DEBUG, INFO, WARN, ERROR }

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
            String time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
                    .format(new Date(timestamp));
            String l;
            switch (level) {
                case DEBUG: l = "D"; break;
                case INFO:  l = "I"; break;
                case WARN:  l = "W"; break;
                case ERROR: l = "E"; break;
                default:    l = "?";
            }
            return time + " " + l + "/" + tag + ": " + message;
        }
    }

    // ── listener ──────────────────────────────────────────────────────────

    public interface Listener {
        void onNewEntry(Entry entry);
    }

    // ── singleton ─────────────────────────────────────────────────────────

    private static final LogStore INSTANCE = new LogStore();
    public static LogStore get() { return INSTANCE; }

    private static final int MAX = 500;
    private final ArrayDeque<Entry> buffer = new ArrayDeque<>(MAX);
    private Listener listener;

    private LogStore() {}

    // ── write ─────────────────────────────────────────────────────────────

    public synchronized void d(String tag, String msg) { add(Level.DEBUG, tag, msg); Log.d(tag, msg); }
    public synchronized void i(String tag, String msg) { add(Level.INFO,  tag, msg); Log.i(tag, msg); }
    public synchronized void w(String tag, String msg) { add(Level.WARN,  tag, msg); Log.w(tag, msg); }
    public synchronized void e(String tag, String msg) { add(Level.ERROR, tag, msg); Log.e(tag, msg); }
    public synchronized void e(String tag, String msg, Throwable t) {
        String full = msg + "\n" + Log.getStackTraceString(t);
        add(Level.ERROR, tag, full);
        Log.e(tag, msg, t);
    }

    private void add(Level level, String tag, String message) {
        if (buffer.size() >= MAX) buffer.pollFirst();
        Entry entry = new Entry(level, tag, message);
        buffer.addLast(entry);
        if (listener != null) listener.onNewEntry(entry);
    }

    // ── read ──────────────────────────────────────────────────────────────

    public synchronized List<Entry> snapshot() {
        return new ArrayList<>(buffer);
    }

    public synchronized void clear() {
        buffer.clear();
    }

    // ── listener (only one at a time — the log screen) ────────────────────

    public synchronized void setListener(Listener l) { this.listener = l; }
    public synchronized void removeListener()        { this.listener = null; }
}