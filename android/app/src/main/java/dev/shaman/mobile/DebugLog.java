package dev.shaman.mobile;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;

import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Debug builds only: appends to Download/nikc/shaman-mobile/logs/shaman-YYYYMMDD.txt
 * (MediaStore, no storage permission; Android 10+), and records crash stack traces
 * before the process dies. Everything also goes to logcat under the "shaman" tag.
 */
final class DebugLog {
  private static final String DIR = "Download/nikc/shaman-mobile/logs/";
  private static final ExecutorService io = Executors.newSingleThreadExecutor();
  private static ContentResolver resolver;
  private static boolean enabled;

  private DebugLog() {}

  /** Call from every entry point (activity, service); safe to call more than once. */
  static synchronized void init(Context c) {
    if (resolver != null) return;
    enabled = (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0 && Build.VERSION.SDK_INT >= 29;
    resolver = c.getApplicationContext().getContentResolver();
    if (!enabled) return;
    Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
      StringWriter sw = new StringWriter();
      e.printStackTrace(new PrintWriter(sw));
      write(line("CRASH", "thread " + t.getName() + "\n" + sw));  // synchronously: the process is dying
      if (previous != null) previous.uncaughtException(t, e);
    });
    i("app", "log started · Android " + Build.VERSION.RELEASE + " · " + Build.MODEL);
  }

  static void i(String tag, String msg) {
    Log.i("shaman", tag + ": " + msg);
    if (enabled) io.execute(() -> write(line(tag, msg)));
  }

  static void e(String tag, String msg, Throwable t) {
    StringWriter sw = new StringWriter();
    if (t != null) t.printStackTrace(new PrintWriter(sw));
    Log.e("shaman", tag + ": " + msg, t);
    if (enabled) io.execute(() -> write(line(tag, "ERROR " + msg + (t == null ? "" : "\n" + sw))));
  }

  private static String line(String tag, String msg) {
    return new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date()) + " [" + tag + "] " + msg + "\n";
  }

  private static synchronized void write(String text) {
    try {
      Uri uri = file();
      if (uri == null) return;
      try (OutputStream out = resolver.openOutputStream(uri, "wa")) {
        if (out != null) out.write(text.getBytes(StandardCharsets.UTF_8));
      }
    } catch (Exception e) {
      Log.w("shaman", "log write failed", e);
    }
  }

  private static Uri cached;
  private static String cachedName;

  /** Today's file: reuse the one this app created, or create it. */
  private static Uri file() {
    String name = "shaman-" + new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date()) + ".txt";  // .txt: MediaStore keeps text/plain names as-is
    if (name.equals(cachedName)) return cached;
    Uri downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
    try (Cursor c = resolver.query(downloads, new String[] {MediaStore.MediaColumns._ID},
        MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
        new String[] {name, DIR}, null)) {
      if (c != null && c.moveToFirst()) cached = Uri.withAppendedPath(downloads, String.valueOf(c.getLong(0)));
      else {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR);
        cached = resolver.insert(downloads, v);
      }
    }
    cachedName = name;
    return cached;
  }
}
