package dev.shaman.mobile;

import android.app.Activity;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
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
 * shaman mobile: a thin client for `shaman serve` (PC, server, or Termux on this phone)
 * with a native-core readout. Gradle-free build, see build-apk.sh.
 */
public class MainActivity extends Activity {
  private static final int BG = 0xFF05070A, PANEL = 0xFF0C1117, PANEL2 = 0xFF121A22, LINE = 0xFF17222C,
      FG = 0xFFE8F3F6, MUTED = 0xFF8AA0AB, CYAN = 0xFF22E4F0, DARK = 0xFF021014, AMBER = 0xFFFFB74D,
      RED = 0xFFEF6B6B, GREEN = 0xFF6FD98A;

  private static java.io.File logFile;
  private final java.util.concurrent.ExecutorService io = Executors.newSingleThreadExecutor();
  private EditText urlField, tokenField, promptField;
  private TextView output, sessionLabel, nativeView, nativeCatalog, jarvisStatus;
  private LinearLayout nativePanel, jarvisPanel;
  private Button micButton;
  private TextView[] tabViews;
  private LinearLayout[] panels;
  private boolean speakReplies = true;
  private TextToSpeech tts;
  private LinearLayout sessionsBox, sessionPanel, connectPanel;
  private ScrollView transcriptScroll;
  private volatile String sessionId = "";
  private String reqUrl = "", reqToken = "";  // captured on the UI thread before a request
  private TextView connectStatus;
  private Button listButton, newButton, sendButton;

  private int dp(float n) { return (int) (n * getResources().getDisplayMetrics().density); }

  private GradientDrawable box(int fill, int stroke, float radius) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(fill);
    g.setCornerRadius(dp(radius));
    if (stroke != 0) g.setStroke(dp(1.2f), stroke);
    return g;
  }

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    setupLogging();

    getWindow().setStatusBarColor(BG);
    getWindow().setNavigationBarColor(BG);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(BG);
    int pad = dp(16);
    root.setOnApplyWindowInsetsListener((v, insets) -> {
      int top, bottom;
      if (android.os.Build.VERSION.SDK_INT >= 30) {
        android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
        android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
        top = bars.top;
        // Android 15 edge-to-edge: the keyboard is an inset, not a window resize.
        bottom = Math.max(bars.bottom, ime.bottom);
      } else {
        top = insets.getSystemWindowInsetTop();
        bottom = insets.getSystemWindowInsetBottom();
      }
      v.setPadding(pad, pad + top, pad, pad + bottom);
      return insets;
    });

    // header: shaman · mobile  + native core pill
    LinearLayout header = new LinearLayout(this);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    TextView brand = new TextView(this);
    SpannableStringBuilder b = new SpannableStringBuilder("shaman");
    b.setSpan(new ForegroundColorSpan(CYAN), 0, 6, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    b.append(" mobile");
    b.setSpan(new ForegroundColorSpan(MUTED), 6, b.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    brand.setText(b);
    brand.setTextSize(22);
    brand.setTypeface(Typeface.DEFAULT_BOLD);
    header.addView(brand, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    nativeView = new TextView(this);
    nativeView.setTextSize(11);
    nativeView.setGravity(Gravity.CENTER);
    nativeView.setPadding(dp(10), dp(4), dp(10), dp(4));
    nativeView.setBackground(box(0xFF082F36, CYAN, 999));
    try {
      nativeView.setText("core " + NativeCore.version() + " · " + NativeCore.builtinProviders() + "p · "
          + NativeCore.builtinModels() + "m");
      nativeView.setTextColor(CYAN);
    } catch (Throwable t) {
      nativeView.setText("core unavailable");
      nativeView.setTextColor(RED);
      log("native core unavailable: " + t);
    }
    header.addView(nativeView);
    root.addView(header, matchWrap(dp(8)));

    // tabs
    LinearLayout tabs = new LinearLayout(this);
    tabs.setOrientation(LinearLayout.HORIZONTAL);
    String[] names = {"Session", "Connect", "Native", "Jarvis"};
    tabViews = new TextView[names.length];
    for (int i = 0; i < names.length; i++) {
      tabViews[i] = tab(names[i]);
      int which = i;
      tabViews[i].setOnClickListener(v -> selectTab(which));
      tabs.addView(tabViews[i], new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }
    root.addView(tabs, matchWrap(dp(12)));

    // ---- Session panel ----
    sessionPanel = new LinearLayout(this);
    sessionPanel.setOrientation(LinearLayout.VERTICAL);
    sessionLabel = label("no session · tap Connect to pick one");
    sessionPanel.addView(sessionLabel, matchWrap(dp(6)));

    transcriptScroll = new ScrollView(this);
    output = new TextView(this);
    output.setTextColor(FG);
    output.setTypeface(Typeface.MONOSPACE);
    output.setTextSize(13.5f);
    output.setTextIsSelectable(true);
    output.setPadding(dp(12), dp(12), dp(12), dp(12));
    output.setBackground(box(PANEL, LINE, 12));
    transcriptScroll.addView(output);
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
    tlp.bottomMargin = dp(10);
    sessionPanel.addView(transcriptScroll, tlp);

    promptField = field("message to send");
    sessionPanel.addView(promptField, matchWrap(dp(8)));
    Button send = button("Send", true);
    sendButton = send;
    send.setOnClickListener(v -> {
      String text = promptField.getText().toString().trim();
      if (text.isEmpty()) return;
      capture();
      promptField.setText("");
      busy(sendButton, true);
      io.execute(() -> sendMessage(text));
    });
    sessionPanel.addView(send, matchWrap(dp(4)));

    // ---- Connect panel ----
    connectPanel = new LinearLayout(this);
    connectPanel.setOrientation(LinearLayout.VERTICAL);
    urlField = field("http://127.0.0.1:4096");
    urlField.setText("http://127.0.0.1:4096");
    urlField.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
    connectPanel.addView(urlField, matchWrap(dp(8)));
    tokenField = field("token (optional on loopback)");
    connectPanel.addView(tokenField, matchWrap(dp(8)));
    connectStatus = label("not connected");
    connectPanel.addView(connectStatus, matchWrap(dp(6)));
    sessionsBox = new LinearLayout(this);
    sessionsBox.setOrientation(LinearLayout.VERTICAL);
    sessionsBox.setPadding(dp(8), dp(8), dp(8), dp(8));
    ScrollView sessionsScroll = new ScrollView(this);
    sessionsScroll.setBackground(box(PANEL, LINE, 12));
    sessionsScroll.addView(sessionsBox);
    connectPanel.addView(sessionsScroll, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    listButton = button("List sessions", false);
    listButton.setOnClickListener(v -> {
      capture();
      busy(listButton, true);
      io.execute(this::listSessions);
    });
    newButton = button("New session", true);
    newButton.setOnClickListener(v -> {
      capture();
      busy(newButton, true);
      io.execute(this::newSession);
    });
    row.addView(listButton, weight(dp(4)));
    row.addView(newButton, weight(dp(4)));
    LinearLayout.LayoutParams rowLp = matchWrap(0);
    rowLp.topMargin = dp(10);
    connectPanel.addView(row, rowLp);

    // ---- Native panel: the real catalog from the C++ core ----
    nativePanel = new LinearLayout(this);
    nativePanel.setOrientation(LinearLayout.VERTICAL);
    nativeCatalog = new TextView(this);
    nativeCatalog.setTextColor(FG);
    nativeCatalog.setTypeface(Typeface.MONOSPACE);
    nativeCatalog.setTextSize(12.5f);
    nativeCatalog.setTextIsSelectable(true);
    nativeCatalog.setPadding(dp(12), dp(12), dp(12), dp(12));
    nativeCatalog.setBackground(box(PANEL, LINE, 12));
    ScrollView nativeScroll = new ScrollView(this);
    nativeScroll.addView(nativeCatalog);
    nativePanel.addView(nativeScroll, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

    // ---- Jarvis panel (alpha): speak a task, hear the answer ----
    jarvisPanel = new LinearLayout(this);
    jarvisPanel.setOrientation(LinearLayout.VERTICAL);
    TextView jarvisPill = new TextView(this);
    jarvisPill.setText("JARVIS · ALPHA");
    jarvisPill.setTextColor(CYAN);
    jarvisPill.setTextSize(11);
    jarvisPill.setGravity(Gravity.CENTER);
    jarvisPill.setBackground(box(0xFF082F36, CYAN, 999));
    jarvisPill.setPadding(dp(10), dp(4), dp(10), dp(4));
    LinearLayout pillRow = new LinearLayout(this);
    pillRow.addView(jarvisPill);
    jarvisPanel.addView(pillRow, matchWrap(dp(10)));
    jarvisStatus = new TextView(this);
    jarvisStatus.setText("Tap Speak, say a task, and shaman answers out loud.\nRuns against the session on the Connect tab.");
    jarvisStatus.setTextColor(MUTED);
    jarvisStatus.setTextSize(14);
    jarvisPanel.addView(jarvisStatus, matchWrap(dp(12)));
    TextView voiceToggle = new TextView(this);
    voiceToggle.setTextColor(CYAN);
    voiceToggle.setTextSize(13);
    voiceToggle.setPadding(dp(2), dp(6), dp(2), dp(6));
    voiceToggle.setText("🔊 voice replies · on");
    voiceToggle.setOnClickListener(v -> {
      speakReplies = !speakReplies;
      voiceToggle.setText(speakReplies ? "🔊 voice replies · on" : "🔇 voice replies · off");
      if (!speakReplies && tts != null) tts.stop();
    });
    jarvisPanel.addView(voiceToggle, matchWrap(dp(4)));
    micButton = button("● Speak", true);
    micButton.setTextSize(18);
    micButton.setPadding(dp(18), dp(16), dp(18), dp(16));
    micButton.setOnClickListener(v -> listen());
    jarvisPanel.addView(micButton, matchWrap(dp(12)));
    TextView jarvisHint = label("Speech uses the system recognizer; replies use the system TTS engine.");
    jarvisPanel.addView(jarvisHint, matchWrap(0));

    panels = new LinearLayout[] {sessionPanel, connectPanel, nativePanel, jarvisPanel};
    for (LinearLayout panel : panels)
      root.addView(panel, new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

    setContentView(root);
    root.requestApplyInsets();
    selectTab(0);
    tts = new TextToSpeech(this, status -> {
      if (status != TextToSpeech.SUCCESS) log("tts init failed: " + status);
    });
  }

  @Override
  protected void onDestroy() {
    if (tts != null) tts.shutdown();
    super.onDestroy();
  }

  // ---- layout helpers -------------------------------------------------------

  private LinearLayout.LayoutParams matchWrap(int bottom) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    p.bottomMargin = bottom;
    return p;
  }

  private LinearLayout.LayoutParams weight(int margin) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
    p.rightMargin = margin;
    return p;
  }

  private TextView label(String text) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(MUTED);
    t.setTextSize(12.5f);
    return t;
  }

  private TextView tab(String text) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setGravity(Gravity.CENTER);
    t.setPadding(0, dp(9), 0, dp(9));
    t.setTextSize(14.5f);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    return t;
  }

  private EditText field(String hint) {
    EditText e = new EditText(this);
    e.setHint(hint);
    e.setHintTextColor(MUTED);
    e.setTextColor(FG);
    e.setTextSize(14.5f);
    e.setBackground(box(PANEL, LINE, 10));
    e.setPadding(dp(12), dp(8), dp(12), dp(8));
    return e;
  }

  private Button button(String text, boolean primary) {
    Button b = new Button(this);
    b.setText(text);
    b.setAllCaps(false);
    b.setTextSize(14.5f);
    b.setTextColor(primary ? DARK : FG);
    b.setBackground(box(primary ? CYAN : PANEL2, primary ? 0 : LINE, 10));
    b.setPadding(dp(14), dp(8), dp(14), dp(8));
    return b;
  }

  private void selectTab(int which) {
    for (int i = 0; i < panels.length; i++) {
      boolean on = i == which;
      panels[i].setVisibility(on ? View.VISIBLE : View.GONE);
      tabViews[i].setBackground(box(on ? PANEL2 : 0, on ? CYAN : 0, 10));
      tabViews[i].setTextColor(on ? CYAN : MUTED);
    }
    if (which == 2 && nativeCatalog.getText().length() == 0) loadCatalog();
  }

  private void loadCatalog() {
    io.execute(() -> {
      try {
        String json = NativeCore.catalog();
        org.json.JSONArray providers = new org.json.JSONArray(json);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int models = 0;
        for (int i = 0; i < providers.length(); i++) {
          org.json.JSONObject p = providers.getJSONObject(i);
          int start = sb.length();
          sb.append(p.optString("name")).append("  ·  ").append(p.optString("id")).append('\n');
          sb.setSpan(new ForegroundColorSpan(CYAN), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
          org.json.JSONArray ms = p.optJSONArray("models");
          for (int j = 0; ms != null && j < ms.length(); j++) {
            org.json.JSONObject m = ms.getJSONObject(j);
            models++;
            String detail = "  " + m.optString("id") + "  ·  " + m.optLong("context") / 1000 + "k ctx"
                + (m.optBoolean("free") ? "  free"
                    : m.optDouble("costInput", 0) > 0
                        ? "  $" + m.optDouble("costInput") + "/$" + m.optDouble("costOutput") : "");
            sb.append(detail).append('\n');
          }
          sb.append('\n');
        }
        sb.insert(0, providers.length() + " providers · " + models + " models from the native core\n\n");
        runOnUiThread(() -> nativeCatalog.setText(sb));
      } catch (Throwable t) {
        log("catalog: " + t);
        runOnUiThread(() -> nativeCatalog.setText("native catalog unavailable: " + t));
      }
    });
  }

  // ---- Jarvis: system recognizer in, TTS out ----

  private void listen() {
    Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your task");
    try {
      startActivityForResult(intent, 1);
    } catch (Exception e) {
      jarvisStatus.setText("no speech recognizer on this device: " + e);
    }
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode != 1 || resultCode != RESULT_OK || data == null) return;
    java.util.ArrayList<String> heard = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
    if (heard == null || heard.isEmpty()) return;
    String text = heard.get(0);
    jarvisStatus.setText("you: " + text);
    setTab(1);  // make sure the session is configured/visible
    capture();
    sendMessage(text);
    setTab(3);
  }

  private void setTab(int which) { selectTab(which); }

  // ---- logging --------------------------------------------------------------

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

  // ---- server client --------------------------------------------------------

  private void capture() {
    reqUrl = base();
    reqToken = tokenField.getText().toString().trim();
  }

  private void busy(Button b, boolean working) {
    b.setEnabled(!working);
    status(working ? "connecting…" : "ready");
  }

  private void status(String text) {
    runOnUiThread(() -> connectStatus.setText(text));
  }

  private String base() {
    String u = urlField.getText().toString().trim();
    while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
    return u;
  }

  private HttpURLConnection open(String path, String method) throws Exception {
    String url = reqUrl.isEmpty() ? base() : reqUrl;
    HttpURLConnection c = (HttpURLConnection) new URL(url + path).openConnection();
    c.setRequestMethod(method);
    c.setConnectTimeout(5000);
    c.setReadTimeout(120000);
    String token = reqUrl.isEmpty() ? tokenField.getText().toString().trim() : reqToken;
    if (!token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
    if (!"GET".equals(method)) {
      c.setDoOutput(true);
      c.setRequestProperty("Content-Type", "application/json");
    }
    return c;
  }

  private static String readAll(InputStream in) throws Exception {
    if (in == null) return "";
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
      runOnUiThread(() -> {
        sessionsBox.removeAllViews();
        if (arr.length() == 0) {
          sessionsBox.addView(label("no sessions yet · create one"));
          return;
        }
        for (int i = 0; i < arr.length(); i++) {
          JSONObject s = arr.optJSONObject(i);
          String id = s.optString("id");
          String title = s.optString("title");
          TextView row = new TextView(this);
          row.setText(title.isEmpty() ? id : title + "\n" + id);
          row.setTextColor(FG);
          row.setTextSize(13);
          row.setPadding(dp(12), dp(9), dp(12), dp(9));
          LinearLayout.LayoutParams lp = matchWrap(dp(6));
          GradientDrawable g = box(PANEL, id.equals(sessionId) ? CYAN : LINE, 10);
          row.setBackground(g);
          row.setOnClickListener(v -> pick(id, title));
          sessionsBox.addView(row, lp);
        }
      });
      status("connected · " + arr.length() + " session(s)");
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
      status("error: " + e.getMessage());
    } finally {
      runOnUiThread(() -> listButton.setEnabled(true));
    }
  }

  private void pick(String id, String title) {
    sessionId = id;
    sessionLabel.setText("session · " + (title.isEmpty() ? id : title));
    selectTab(0);
    capture();
    io.execute(this::listSessions);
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
      String id = new JSONObject(body).optString("id");
      sessionId = id;
      runOnUiThread(() -> {
        sessionLabel.setText("session · " + id);
        selectTab(0);
        append("new session " + id + "\n", CYAN);
      });
      status("created " + id);
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
      status("error: " + e.getMessage());
    } finally {
      runOnUiThread(() -> newButton.setEnabled(true));
    }
  }

  private void sendMessage(String text) {
    try {
      if (sessionId.isEmpty()) {
        newSession();
        if (sessionId.isEmpty()) return;
      }
      HttpURLConnection c = open("/session/" + sessionId + "/message", "POST");
      JSONObject req = new JSONObject().put("text", text);
      try (OutputStream out = c.getOutputStream()) {
        out.write(req.toString().getBytes());
      }
      int code = c.getResponseCode();
      if (code >= 400) { show("HTTP " + code + ": " + readAll(c.getErrorStream())); return; }
      append("\n› " + text + "\n", MUTED);
      BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()));
      StringBuilder reply = new StringBuilder();
      String event = "";
      for (String line; (line = r.readLine()) != null; ) {
        if (line.startsWith("event: ")) event = line.substring(7).trim();
        else if (line.startsWith("data: ")) {
          JSONObject d = new JSONObject(line.substring(6));
          if ("text".equals(event)) {
            reply.append(d.optString("text"));
            append(d.optString("text"), FG);
          }
          else if ("tool_start".equals(event)) append("\n» " + d.optString("name") + " " + d.optString("input") + "\n", MUTED);
          else if ("permission".equals(event)) append("\n[permission] " + d.optString("title") + "\n", AMBER);
          else if ("error".equals(event)) append("\n[error] " + d.optString("message") + "\n", RED);
          else if ("done".equals(event)) {
            append("\n[done · $" + d.optDouble("cost", 0) + "]\n", GREEN);
            String spoken = reply.toString().trim();
            if (speakReplies && !spoken.isEmpty()) {
              runOnUiThread(() -> {
                jarvisStatus.setText("shaman: " + spoken);
                if (tts != null) tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "turn");
              });
            }
            break;
          }
        }
      }
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
    } finally {
      runOnUiThread(() -> sendButton.setEnabled(true));
    }
  }

  // ---- transcript output ------------------------------------------------------

  private void append(String text, int color) {
    runOnUiThread(() -> {
      SpannableStringBuilder sb = new SpannableStringBuilder(output.getText());
      int start = sb.length();
      sb.append(text);
      sb.setSpan(new ForegroundColorSpan(color), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
      output.setText(sb);
      transcriptScroll.post(() -> transcriptScroll.fullScroll(View.FOCUS_DOWN));
    });
  }

  private void show(String s) {
    runOnUiThread(() -> {
      output.setText("");
      append(s + "\n", MUTED);
    });
  }
}
