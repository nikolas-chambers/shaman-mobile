package dev.shaman.mobile;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Executors;

/**
 * Thin client for a `shaman serve` instance (PC, server, or Termux on this phone),
 * plus a native-core readout. Gradle-free APK, see build-apk.sh.
 */
public class MainActivity extends Activity {
  private static java.io.File logFile;
  private final java.util.concurrent.ExecutorService io = Executors.newSingleThreadExecutor();
  private EditText urlField;
  private EditText tokenField;
  private EditText promptField;
  private TextView output;
  private volatile String sessionId = "";

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    setupLogging();

    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    int pad = (int) (16 * getResources().getDisplayMetrics().density);
    col.setPadding(pad, pad, pad, pad);

    TextView nativeView = new TextView(this);
    try {
      nativeView.setText("shaman core " + NativeCore.version() + " · " + NativeCore.builtinProviders()
          + " providers · " + NativeCore.builtinModels() + " models");
    } catch (Throwable t) {
      nativeView.setText("native core unavailable: " + t);
      log("native core unavailable: " + t);
    }
    col.addView(nativeView);

    urlField = new EditText(this);
    urlField.setText("http://127.0.0.1:4096");
    urlField.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
    col.addView(urlField);

    tokenField = new EditText(this);
    tokenField.setHint("token (optional on loopback)");
    col.addView(tokenField);

    LinearLayout row = new LinearLayout(this);
    Button list = new Button(this);
    list.setText("List sessions");
    list.setOnClickListener(v -> run(this::listSessions));
    Button fresh = new Button(this);
    fresh.setText("New session");
    fresh.setOnClickListener(v -> run(this::newSession));
    row.addView(list);
    row.addView(fresh);
    col.addView(row);

    promptField = new EditText(this);
    promptField.setHint("message to send");
    col.addView(promptField);

    Button send = new Button(this);
    send.setText("Send");
    send.setOnClickListener(v -> run(this::sendMessage));
    col.addView(send);

    output = new TextView(this);
    output.setTypeface(android.graphics.Typeface.MONOSPACE);
    output.setTextIsSelectable(true);
    col.addView(output);

    ScrollView scroll = new ScrollView(this);
    scroll.addView(col);
    setContentView(scroll);
  }

  private void setupLogging() {
    java.io.File dir = new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
        android.os.Environment.DIRECTORY_DOWNLOADS), "nikc/shaman-mobile/logs");
    try {
      if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("mkdir failed");
      logFile = new java.io.File(dir, "shaman-mobile.log");
      if (!logFile.canWrite()) throw new java.io.IOException("not writable");
    } catch (Exception e) {  // scoped storage: fall back to the app-specific external dir
      java.io.File fallback = getExternalFilesDir("logs");
      if (fallback != null) {
        fallback.mkdirs();
        logFile = new java.io.File(fallback, "shaman-mobile.log");
      }
    }
    Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
      java.io.StringWriter trace = new java.io.StringWriter();
      error.printStackTrace(new java.io.PrintWriter(trace));
      log("FATAL on " + thread.getName() + ":\n" + trace);
      android.os.Process.killProcess(android.os.Process.myPid());
    });
    log("started · log " + (logFile == null ? "(no writable log dir)" : logFile));
  }

  private static synchronized void log(String message) {
    if (logFile == null) return;
    try (java.io.FileWriter w = new java.io.FileWriter(logFile, true)) {
      w.write(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
          + "  " + message + '\n');
    } catch (Exception ignored) {
    }
  }

  private void run(Runnable task) {
    io.execute(task);
  }

  private String base() {
    String u = urlField.getText().toString().trim();
    while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
    return u;
  }

  private HttpURLConnection open(String path, String method) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(base() + path).openConnection();
    c.setRequestMethod(method);
    c.setConnectTimeout(5000);
    c.setReadTimeout(120000);
    String token = tokenField.getText().toString().trim();
    if (!token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
    if (!"GET".equals(method)) {
      c.setDoOutput(true);
      c.setRequestProperty("Content-Type", "application/json");
    }
    return c;
  }

  private static String readAll(InputStream in) throws Exception {
    StringBuilder sb = new StringBuilder();
    BufferedReader r = new BufferedReader(new InputStreamReader(in));
    for (String line; (line = r.readLine()) != null; ) sb.append(line).append('\n');
    return sb.toString();
  }

  private void listSessions() {
    try {
      HttpURLConnection c = open("/session", "GET");
      int code = c.getResponseCode();
      String body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
      if (code >= 400) { show("HTTP " + code + ": " + body); return; }
      JSONArray arr = new JSONArray(body);
      StringBuilder sb = new StringBuilder(arr.length() + " session(s)\n");
      for (int i = 0; i < arr.length(); i++) {
        JSONObject s = arr.getJSONObject(i);
        sb.append("· ").append(s.optString("id")).append("  ").append(s.optString("title")).append('\n');
      }
      show(sb.toString());
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
    }
  }

  private void newSession() {
    try {
      HttpURLConnection c = open("/session", "POST");
      try (OutputStream out = c.getOutputStream()) {
        out.write("{}".getBytes());
      }
      int code = c.getResponseCode();
      String body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
      if (code >= 400) { show("HTTP " + code + ": " + body); return; }
      sessionId = new JSONObject(body).optString("id");
      show("new session " + sessionId);
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
    }
  }

  private void sendMessage() {
    try {
      if (sessionId.isEmpty()) {
        newSession();
        if (sessionId.isEmpty()) return;
      }
      HttpURLConnection c = open("/session/" + sessionId + "/message", "POST");
      JSONObject req = new JSONObject().put("text", promptField.getText().toString());
      try (OutputStream out = c.getOutputStream()) {
        out.write(req.toString().getBytes());
      }
      int code = c.getResponseCode();
      if (code >= 400) { show("HTTP " + code + ": " + readAll(c.getErrorStream())); return; }
      BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()));
      String event = "";
      for (String line; (line = r.readLine()) != null; ) {
        if (line.startsWith("event: ")) event = line.substring(7).trim();
        else if (line.startsWith("data: ")) {
          JSONObject d = new JSONObject(line.substring(6));
          if ("text".equals(event)) append(d.optString("text"));
          else if ("tool_start".equals(event)) append("\n» " + d.optString("name") + " " + d.optString("input") + "\n");
          else if ("permission".equals(event)) append("\n[permission] " + d.optString("title") + "\n");
          else if ("error".equals(event)) append("\n[error] " + d.optString("message") + "\n");
          else if ("done".equals(event)) {
            append("\n[done · $" + d.optDouble("cost", 0) + "]\n");
            break;
          }
        }
      }
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
    }
  }

  private void append(String s) {
    runOnUiThread(() -> output.append(s));
  }

  private void show(String s) {
    runOnUiThread(() -> output.setText(s));
  }
}
