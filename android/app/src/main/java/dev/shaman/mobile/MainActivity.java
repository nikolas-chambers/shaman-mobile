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
import android.widget.FrameLayout;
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
  // The shaman homepage theme: near-black, cyan accent, blue-grey surfaces (docs/index.html).
  private static final int BG = 0xFF05070A, PANEL = 0xFF0C1117, PANEL2 = 0xFF121A22, LINE = 0xFF17222C,
      GREY = 0xFF1A2129, FG = 0xFFE8F3F6, MUTED = 0xFF8AA0AB, CYAN = 0xFF22E4F0, CYAN_DIM = 0xFF0FB5C2,
      DARK = 0xFF021014, AMBER = 0xFFFFB74D, RED = 0xFFEF6B6B, GREEN = 0xFF6FD98A, CODE_BG = 0xFF0C1117;

  private static java.io.File logFile;
  private final java.util.concurrent.ExecutorService io = Executors.newFixedThreadPool(3);  // a stream must not block later calls
  private EditText urlField, tokenField, promptField;
  // Native shaman: chats can run on the server or right here (NativeEngine). Each keeps its own
  // last-chat pref; the engine starts lazily with the provider keys from the Connections screen.
  private volatile boolean nativeMode;
  private volatile boolean engineReady;
  private final java.util.Map<String, Object[]> nativeWaits = new java.util.concurrent.ConcurrentHashMap<>();  // id -> {latch, answer[]}
  private static final String[][] NATIVE_KEYS = {
      {"OpenRouter", "OPENROUTER_API_KEY"}, {"Anthropic", "ANTHROPIC_API_KEY"},
      {"OpenAI", "OPENAI_API_KEY"}, {"Google Gemini", "GEMINI_API_KEY"}};
  private View thinkingView;          // "thinking" dots until the first words or tool call
  private TextView jumpButton;         // "jump to latest" when scrolled up
  private TextView lastUserBubble;     // the newest prompt: long-press offers edit / retry
  private LinearLayout queueBox;     // messages typed while a reply runs, sent in order when it ends
  private final java.util.ArrayDeque<Object[]> queued = new java.util.ArrayDeque<>();  // {text, bubble}
  private volatile TextView promoteBubble;  // the queued bubble the next sendMessage() promotes
  private TextView stopButton, micButton;
  private LinearLayout transcript;   // one view per message: user bubbles, reply text, muted notes
  private TextView lastView;          // the view the next append() of the same color extends
  private int lastColor;
  private final StringBuilder lastRaw = new StringBuilder();
  private TextView sessionLabel, sessionSettings, nativeView, nativeCatalog, jarvisStatus, sectionTitle, connectStatus, assistantPill;
  private LinearLayout modelsBox;            // Models page: one card per provider
  private org.json.JSONArray catalogData;    // native core catalog, loaded on first visit
  private LinearLayout sessionsBox, sessionPanel, connectPanel, nativePanel, jarvisPanel, settingsPanel, aboutPanel, drawer;
  private ScrollView transcriptScroll;
  private Button listButton, newButton, sendButton;
  private String reqUrl = "", reqToken = "";
  private String assistantName = "Assistant";
  private String sessModel = "", sessEffort = "", sessAgent = "", sessPersonality = "", sessPersonalityPrompt = "", sessPersonalityName = "", sessVoice = "";
  private double sessPitch = 0, sessRate = 0;
  private String personalityName = "Default", personalityPrompt = "";
  private double personaPitch = 1.0, personaRate = 1.0;
  private TextView personalityView;
  private TextView userEcho, assistantEcho, wakeToggleView, wakePhraseView, bubbleToggleView, reconnectToggleView;
  private boolean autoReconnect = true;
  private boolean pendingBubble;
  private String customWake = "";
  private boolean wakeMode;
  private int listenMode;  // 0 = command, 1 = wake word
  private boolean pendingWakePermission;
  private android.media.AudioManager audio;
  private boolean muted;
  private final StringBuilder assistantEchoText = new StringBuilder();
  private volatile String sessionId = "";
  private volatile int streams;  // open reply streams in this app
  private volatile boolean busyElsewhere;  // the server says the session is busy
  private String curatedJson = "";  // bundled model DB (assets/models.json)
  private View scrimView;
  private TextView[] navViews;
  private TextView connView, drawerConn, chipModel, chipEffort, chipAgent, newChatButton;
  private String chatTitle = "Chat";
  private int connState = 0;          // 0 unknown, 1 connected, 2 unreachable
  private volatile boolean quietList;  // refresh Recents without toasts
  private View[] panels;
  private TextView orb;
  private WaveView wave;
  private android.speech.SpeechRecognizer speech;
  private int voiceState;  // 0 idle, 1 listening, 2 thinking, 3 speaking
  private float lastRms;
  private final android.os.Handler anim = new android.os.Handler(android.os.Looper.getMainLooper());
  private boolean speakReplies = true;
  private TextView voiceToggleView;
  private TextToSpeech tts;
  private TextView voicePickView, pitchView;
  // label, display name, style prompt, tts pitch, tts rate
  private static final String[][] PERSONALITIES = {
    {"Default", "Assistant", "", "1.0", "1.0"},
    {"Concise", "Ops", "Keep answers as short as possible. No filler, no restating the question.", "1.0", "1.08"},
    {"Mentor", "Sage", "Explain briefly as you go, like a patient senior engineer teaching a junior.", "0.95", "0.92"},
    {"Playful", "Spark", "Be playful with light humor, never at the cost of technical accuracy.", "1.15", "1.05"},
    {"Formal", "Emissary", "Be precise and formal. No slang, no emoji.", "0.9", "0.95"},
    {"Custom", "", "", "1.0", "1.0"},
  };
  private static final String[] TAB_NAMES = {"Chat", "Connections", "Models", "Voice", "Settings", "About"};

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
    DebugLog.init(this);
    setupLogging();
    getWindow().setStatusBarColor(BG);
    getWindow().setNavigationBarColor(BG);

    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(BG);
    if (android.os.Build.VERSION.SDK_INT >= 26) {
      root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    }
    root.setOnApplyWindowInsetsListener((v, insets) -> {
      int top, bottom;
      if (android.os.Build.VERSION.SDK_INT >= 30) {
        android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
        android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
        top = bars.top;
        bottom = Math.max(bars.bottom, ime.bottom);  // Android 15: the keyboard is an inset
      } else {
        top = insets.getSystemWindowInsetTop();
        bottom = insets.getSystemWindowInsetBottom();
      }
      v.setPadding(0, top, 0, bottom);
      return insets;
    });

    int pad = dp(16);

    // ---- content: one header row, then a full-size panel host ----
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setPadding(pad, pad, pad, pad);

    // Top bar: menu, then title over a "where this chat runs" line, then new chat (chat only).
    LinearLayout header = new LinearLayout(this);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    TextView burger = new TextView(this);
    burger.setText("\u2630");
    burger.setTextSize(21);
    burger.setTextColor(FG);
    burger.setPadding(dp(4), dp(6), dp(16), dp(6));
    burger.setContentDescription("Menu");
    burger.setOnClickListener(v -> toggleDrawer());
    header.addView(burger);
    LinearLayout titleCol = new LinearLayout(this);
    titleCol.setOrientation(LinearLayout.VERTICAL);
    sectionTitle = new TextView(this);
    sectionTitle.setTextColor(FG);
    sectionTitle.setTextSize(17);
    sectionTitle.setTypeface(Typeface.DEFAULT_BOLD);
    sectionTitle.setSingleLine(true);
    sectionTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
    titleCol.addView(sectionTitle);
    connView = new TextView(this);
    connView.setTextSize(12);
    connView.setSingleLine(true);
    connView.setEllipsize(android.text.TextUtils.TruncateAt.END);
    titleCol.addView(connView);
    titleCol.setOnClickListener(v -> {
      if (panels[0].getVisibility() == View.VISIBLE) sessionSettingsDialog();
    });
    header.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    newChatButton = new TextView(this);
    newChatButton.setText("\u270E");
    newChatButton.setTextSize(17);
    newChatButton.setTextColor(CYAN);
    newChatButton.setGravity(Gravity.CENTER);
    newChatButton.setContentDescription("New chat");
    pressable(newChatButton, box(PANEL2, 0, 999));
    newChatButton.setOnClickListener(v -> newChat());
    header.addView(newChatButton, new LinearLayout.LayoutParams(dp(40), dp(40)));
    curatedJson = loadCuratedDb();
    nativeView = new TextView(this);  // core readout: shown on the Models page
    nativeView.setTextSize(12);
    try {
      nativeView.setText("core " + NativeCore.version() + " · " + NativeCore.builtinProviders() + " providers · "
          + NativeCore.mergedModels(curatedJson) + " models");
      nativeView.setTextColor(MUTED);
    } catch (Throwable t) {
      nativeView.setText("core unavailable");
      nativeView.setTextColor(RED);
      log("native core unavailable: " + t);
    }
    assistantPill = new TextView(this);  // assistant name: shown on the Voice page
    assistantPill.setTextSize(11);
    assistantPill.setGravity(Gravity.CENTER);
    assistantPill.setPadding(dp(10), dp(4), dp(10), dp(4));
    assistantPill.setBackground(box(PANEL2, 0, 999));
    assistantPill.setTextColor(FG);
    content.addView(header, matchWrap(dp(8)));

    FrameLayout panelHost = new FrameLayout(this);

    // ---- Session panel ----
    sessionPanel = new LinearLayout(this);
    sessionPanel.setOrientation(LinearLayout.VERTICAL);
    sessionLabel = label("");     // legacy holder; the top bar shows the chat title
    sessionSettings = label("");  // legacy holder; the chips under the composer show the settings

    transcriptScroll = new ScrollView(this);
    transcript = new LinearLayout(this);
    transcript.setOrientation(LinearLayout.VERTICAL);
    transcript.setPadding(dp(2), dp(8), dp(2), dp(12));
    LinearLayout scrollBody = new LinearLayout(this);
    scrollBody.setOrientation(LinearLayout.VERTICAL);
    scrollBody.addView(transcript);
    queueBox = new LinearLayout(this);
    queueBox.setOrientation(LinearLayout.VERTICAL);
    queueBox.setPadding(dp(2), 0, dp(2), dp(12));
    scrollBody.addView(queueBox);
    transcriptScroll.addView(scrollBody);
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
    tlp.bottomMargin = dp(10);
    FrameLayout transcriptFrame = new FrameLayout(this);
    transcriptFrame.addView(transcriptScroll, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    jumpButton = new TextView(this);
    jumpButton.setText("\u2193");
    jumpButton.setTextSize(17);
    jumpButton.setTextColor(FG);
    jumpButton.setGravity(Gravity.CENTER);
    jumpButton.setContentDescription("Jump to latest");
    jumpButton.setElevation(dp(6));
    pressable(jumpButton, box(PANEL2, LINE, 999));
    jumpButton.setVisibility(View.GONE);
    jumpButton.setOnClickListener(v -> transcriptScroll.fullScroll(View.FOCUS_DOWN));
    FrameLayout.LayoutParams jlp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
    jlp.bottomMargin = dp(10);
    transcriptFrame.addView(jumpButton, jlp);
    transcriptScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> jumpButton.setVisibility(atBottom() ? View.GONE : View.VISIBLE));
    sessionPanel.addView(transcriptFrame, tlp);

    promptField = field("Message shaman");
    promptField.setBackground(null);
    promptField.setMinLines(2);  // room for a second line, like Claude's composer
    promptField.setMaxLines(8);
    promptField.setGravity(Gravity.TOP | Gravity.START);
    promptField.setPadding(dp(16), dp(14), dp(16), dp(4));
    // Composer: the text box on top, a row of buttons under it (+ on the left; mic, stop, send right).
    LinearLayout composerBox = new LinearLayout(this);
    composerBox.setOrientation(LinearLayout.VERTICAL);
    composerBox.setBackground(box(PANEL2, LINE, 26));
    composerBox.addView(promptField, matchWrap(0));
    LinearLayout composer = new LinearLayout(this);
    composer.setOrientation(LinearLayout.HORIZONTAL);
    composer.setGravity(Gravity.CENTER_VERTICAL);
    composer.setPadding(dp(8), dp(2), dp(8), dp(8));
    composerBox.addView(composer, matchWrap(0));
    TextView plus = new TextView(this);
    plus.setText("+");
    plus.setTextSize(22);
    plus.setTextColor(FG);
    plus.setGravity(Gravity.CENTER);
    plus.setIncludeFontPadding(false);
    plus.setContentDescription("More options");
    pressable(plus, box(0, LINE, 999));
    plus.setOnClickListener(v -> plusMenu());
    composer.addView(plus, new LinearLayout.LayoutParams(dp(40), dp(40)));
    composer.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
    Button send = new Button(this);
    send.setAllCaps(false);
    send.setTextSize(18);
    send.setTypeface(Typeface.DEFAULT_BOLD);
    send.setPadding(0, 0, 0, 0);
    send.setMinWidth(0);
    send.setMinimumWidth(0);
    send.setMinHeight(0);
    send.setMinimumHeight(0);
    send.setStateListAnimator(null);
    stopButton = new TextView(this);
    stopButton.setText("\u25A0");
    stopButton.setTextSize(15);
    stopButton.setTextColor(FG);
    stopButton.setGravity(Gravity.CENTER);
    stopButton.setContentDescription("Stop");
    pressable(stopButton, box(LINE, 0, 999));
    stopButton.setVisibility(View.GONE);
    stopButton.setOnClickListener(v -> {  // stop the running reply; anything queued goes next
      capture();
      io.execute(this::abortSession);
    });
    LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(dp(40), dp(40));
    stlp.rightMargin = dp(6);
    composer.addView(stopButton, stlp);
    TextView mic = new TextView(this);
    micButton = mic;
    mic.setGravity(Gravity.CENTER);
    mic.setBackground(null);
    android.graphics.drawable.Drawable micIcon = getDrawable(android.R.drawable.ic_btn_speak_now);
    if (micIcon != null) {
      micIcon = micIcon.mutate();
      micIcon.setTint(FG);
      micIcon.setBounds(0, 0, dp(20), dp(20));
      mic.setCompoundDrawables(micIcon, null, null, null);
      mic.setPadding(dp(10), 0, 0, 0);  // (40 dp button - 20 dp icon) / 2: an icon-only TextView draws it at the left edge
      mic.setCompoundDrawablePadding(0);
    } else {
      mic.setText("mic");
    }
    mic.setContentDescription("Speak");
    pressable(mic, box(GREY, 0, 999));
    mic.setOnClickListener(v -> onVoiceTap());
    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(40), dp(40));
    mlp.rightMargin = dp(6);
    composer.addView(mic, mlp);
    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(40), dp(40));
    composer.addView(send, slp);
    sendButton = send;
    sendMode(false);
    send.setOnLongClickListener(v -> {
      capture();
      io.execute(this::abortSession);
      return true;
    });
    send.setOnClickListener(v -> {
      String text = promptField.getText().toString().trim();
      if (text.isEmpty()) return;
      v.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
      transcriptScroll.post(() -> transcriptScroll.fullScroll(View.FOCUS_DOWN));  // your own message: go to it
      capture();
      promptField.setText("");
      if (streams > 0 || busyElsewhere) {  // busy: queue it, send when the reply ends
        enqueue(text);
        return;
      }
      busy(sendButton, true);
      sendMode(true);  // Stop right away, not after the server answers
      io.execute(() -> sendMessage(text));
    });
    sessionPanel.addView(composerBox, matchWrap(dp(6)));
    android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
    chipScroll.setHorizontalScrollBarEnabled(false);
    LinearLayout chips = new LinearLayout(this);
    chips.setOrientation(LinearLayout.HORIZONTAL);
    chipModel = chip("model · default", v -> chooseModel());
    chipEffort = chip("effort · default", v -> chooseEffort());
    chipAgent = chip("agent · default", v -> chooseAgent());
    chips.addView(chipModel);
    chips.addView(chipEffort);
    chips.addView(chipAgent);
    chips.addView(chip("\u22EF", v -> sessionSettingsDialog()));
    chipScroll.addView(chips);
    sessionPanel.addView(chipScroll, matchWrap(0));

    // ---- Connect panel ----
    connectPanel = new LinearLayout(this);
    connectPanel.setOrientation(LinearLayout.VERTICAL);
    urlField = field("http://127.0.0.1:4096");
    urlField.setText("http://127.0.0.1:4096");
    urlField.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
    connectPanel.addView(urlField, matchWrap(dp(8)));
    tokenField = field("token (optional on loopback)");
    android.content.SharedPreferences prefs = getSharedPreferences("shaman", MODE_PRIVATE);
    assistantName = prefs.getString("assistant_name", assistantName);
    wakeMode = prefs.getBoolean("wake_word", false);
    autoReconnect = prefs.getBoolean("auto_reconnect", true);
    customWake = prefs.getString("wake_phrase", "");
    personalityName = prefs.getString("personality", personalityName);
    personalityPrompt = prefs.getString("personality_prompt", personalityPrompt);
    personaPitch = Double.parseDouble(prefs.getString("persona_pitch", String.valueOf(personaPitch)));
    personaRate = Double.parseDouble(prefs.getString("persona_rate", String.valueOf(personaRate)));
    if (prefs.contains("url")) urlField.setText(prefs.getString("url", ""));
    tokenField.setText(SecureStore.get(prefs, "token"));
    connectPanel.addView(tokenField, matchWrap(dp(8)));
    connectStatus = label("not connected");
    connectPanel.addView(connectStatus, matchWrap(dp(6)));
    sessionsBox = new LinearLayout(this);  // Recents: shown in the drawer
    sessionsBox.setOrientation(LinearLayout.VERTICAL);
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    listButton = button("Connect", true);
    listButton.setOnClickListener(v -> {
      capture();
      busy(listButton, true);
      status("listing sessions on " + reqUrl + "…");
      io.execute(this::listSessions);
    });
    newButton = button("New chat", false);
    newButton.setOnClickListener(v -> newChat());
    row.addView(listButton, weight(dp(4)));
    row.addView(newButton, weight(dp(4)));
    LinearLayout.LayoutParams rowLp = matchWrap(0);
    rowLp.topMargin = dp(10);
    connectPanel.addView(row, rowLp);

    // ---- Native panel: the real catalog from the C++ core ----
    nativePanel = new LinearLayout(this);
    nativePanel.setOrientation(LinearLayout.VERTICAL);
    nativePanel.addView(nativeView, matchWrap(dp(10)));
    EditText modelSearch = field("Search models");
    modelSearch.addTextChangedListener(new android.text.TextWatcher() {
      @Override public void afterTextChanged(android.text.Editable e) { renderCatalog(e.toString()); }
      @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
      @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
    });
    nativePanel.addView(modelSearch, matchWrap(dp(10)));
    modelsBox = new LinearLayout(this);
    modelsBox.setOrientation(LinearLayout.VERTICAL);
    ScrollView nativeScroll = new ScrollView(this);
    nativeScroll.addView(modelsBox);
    nativePanel.addView(nativeScroll, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

    // ---- Assistant panel (alpha): speak a task, watch the waves, hear the answer ----
    jarvisPanel = new LinearLayout(this);
    jarvisPanel.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    pillLp.gravity = Gravity.CENTER_HORIZONTAL;
    jarvisPanel.addView(assistantPill, pillLp);
    FrameLayout stage = new FrameLayout(this);
    LinearLayout stageColumn = new LinearLayout(this);
    stageColumn.setOrientation(LinearLayout.VERTICAL);
    stageColumn.setGravity(Gravity.CENTER);
    wave = new WaveView(this);
    wave.setColor(CYAN);
    stageColumn.addView(wave, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(56)));  // skinny strip, above the words
    userEcho = echoView();
    stageColumn.addView(userEcho, matchWrap(dp(4)));
    orb = new TextView(this);
    orb.setTextSize(18);
    orb.setTypeface(Typeface.DEFAULT_BOLD);
    orb.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(dp(150), dp(150));
    orbLp.topMargin = dp(18);
    orbLp.gravity = Gravity.CENTER_HORIZONTAL;
    stageColumn.addView(orb, orbLp);
    assistantEcho = echoView();
    stageColumn.addView(assistantEcho, matchWrap(dp(4)));
    jarvisStatus = new TextView(this);
    jarvisStatus.setTextColor(MUTED);
    jarvisStatus.setTextSize(14);
    jarvisStatus.setGravity(Gravity.CENTER);
    jarvisStatus.setPadding(dp(6), dp(16), dp(6), dp(6));
    stageColumn.addView(jarvisStatus, matchWrap(dp(6)));
    stage.addView(stageColumn, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    jarvisPanel.addView(stage, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
    jarvisPanel.addView(label("Voice runs through the system recognizer and TTS engine; replies go to the chat that's open."), matchWrap(0));
    orb.setOnClickListener(v -> onVoiceTap());
    setVoiceState(0);
    jarvisStatus.setText("Tap Speak and say a task.");

    // ---- Settings panel ----
    settingsPanel = new LinearLayout(this);
    settingsPanel.setOrientation(LinearLayout.VERTICAL);
    settingsPanel.addView(label("ASSISTANT"), matchWrap(dp(6)));
    EditText nameField = field("assistant name");
    nameField.setText(assistantName);
    settingsPanel.addView(nameField, matchWrap(dp(8)));
    Button saveName = button("Save name", true);
    saveName.setOnClickListener(v -> {
      String n = nameField.getText().toString().trim();
      if (n.isEmpty()) return;
      assistantName = n;
      getSharedPreferences("shaman", MODE_PRIVATE).edit().putString("assistant_name", n).apply();
      updateAssistantPill();
      updateWakeToggle();
    });
    settingsPanel.addView(saveName, matchWrap(dp(16)));
    settingsPanel.addView(label("VOICE"), matchWrap(dp(6)));
    voiceToggleView = new TextView(this);
    voiceToggleView.setTextColor(CYAN);
    voiceToggleView.setTextSize(15);
    voiceToggleView.setPadding(dp(2), dp(10), dp(2), dp(10));
    voiceToggleView.setOnClickListener(v -> toggleVoice());
    updateVoiceToggle();
    settingsPanel.addView(voiceToggleView, matchWrap(dp(8)));
    Button testVoice = button("Test voice", false);
    testVoice.setOnClickListener(v -> {
      if (tts != null) tts.speak("Shaman here. Voice is working.", TextToSpeech.QUEUE_FLUSH, null, "test");
    });
    settingsPanel.addView(testVoice, matchWrap(dp(8)));
    voicePickView = new TextView(this);
    voicePickView.setTextColor(CYAN);
    voicePickView.setTextSize(15);
    voicePickView.setPadding(dp(2), dp(10), dp(2), dp(10));
    voicePickView.setOnClickListener(v -> pickVoice());
    settingsPanel.addView(voicePickView, matchWrap(dp(2)));
    pitchView = new TextView(this);
    pitchView.setTextColor(CYAN);
    pitchView.setTextSize(15);
    pitchView.setPadding(dp(2), dp(10), dp(2), dp(10));
    pitchView.setOnClickListener(v -> {
      android.content.SharedPreferences pp = getSharedPreferences("shaman", MODE_PRIVATE);
      int next = (pp.getInt("tts_pitch", 1) + 1) % Voices.PITCHES.length;
      pp.edit().putInt("tts_pitch", next).apply();
      applyVoice();
      if (tts != null) tts.speak("This is how I sound now.", TextToSpeech.QUEUE_FLUSH, null, "preview");
    });
    settingsPanel.addView(pitchView, matchWrap(dp(14)));
    updateVoicePick();
    settingsPanel.addView(label("WAKE WORDS"), matchWrap(dp(6)));
    wakeToggleView = new TextView(this);
    wakeToggleView.setTextColor(CYAN);
    wakeToggleView.setTextSize(15);
    wakeToggleView.setPadding(dp(2), dp(10), dp(2), dp(10));
    wakeToggleView.setOnClickListener(v -> {
      wakeMode = !wakeMode;
      getSharedPreferences("shaman", MODE_PRIVATE).edit().putBoolean("wake_word", wakeMode).apply();
      updateWakeToggle();
    updatePersonalityView();
      if (wakeMode) {
        pendingWakePermission = true;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED)
          requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, 7);
        else startWakeLoop();
      }
      else if (!wakeMode && listenMode == 1) {
        speech.cancel();
        setVoiceState(0);
      }
    });
    settingsPanel.addView(wakeToggleView, matchWrap(dp(2)));
    settingsPanel.addView(label("(this is a continuous live mic listening for your wake words)"), matchWrap(dp(4)));
    wakePhraseView = new TextView(this);
    wakePhraseView.setTextColor(CYAN);
    wakePhraseView.setTextSize(15);
    wakePhraseView.setPadding(dp(2), dp(8), dp(2), dp(8));
    wakePhraseView.setOnClickListener(v -> wakePhraseDialog());
    settingsPanel.addView(wakePhraseView, matchWrap(dp(4)));
    settingsPanel.addView(label("Wake words run only while the app is open on the Assistant tab. Android blocks background microphone use, so they cannot run with the screen off."), matchWrap(dp(14)));
    settingsPanel.addView(label("FLOATING BUBBLE"), matchWrap(dp(6)));
    bubbleToggleView = new TextView(this);
    bubbleToggleView.setTextColor(CYAN);
    bubbleToggleView.setTextSize(15);
    bubbleToggleView.setPadding(dp(2), dp(10), dp(2), dp(10));
    bubbleToggleView.setOnClickListener(v -> toggleBubble());
    settingsPanel.addView(bubbleToggleView, matchWrap(dp(4)));
    settingsPanel.addView(label("A draggable circle over other apps that listens for your wake words in the background (including with the screen off, unless your phone's battery manager stops it). Needs the \"display over other apps\" permission."), matchWrap(dp(14)));
    settingsPanel.addView(label("PERSONALITY"), matchWrap(dp(6)));
    personalityView = new TextView(this);
    personalityView.setTextColor(CYAN);
    personalityView.setTextSize(15);
    personalityView.setPadding(dp(2), dp(10), dp(2), dp(10));
    personalityView.setOnClickListener(v -> personalityDialog());
    settingsPanel.addView(personalityView, matchWrap(dp(4)));
    settingsPanel.addView(label("CONNECTION"), matchWrap(dp(6)));
    reconnectToggleView = new TextView(this);
    reconnectToggleView.setTextColor(CYAN);
    reconnectToggleView.setTextSize(15);
    reconnectToggleView.setPadding(dp(2), dp(10), dp(2), dp(10));
    reconnectToggleView.setOnClickListener(v -> {
      autoReconnect = !autoReconnect;
      getSharedPreferences("shaman", MODE_PRIVATE).edit().putBoolean("auto_reconnect", autoReconnect).apply();
      updateReconnectToggle();
    });
    settingsPanel.addView(reconnectToggleView, matchWrap(dp(4)));
    settingsPanel.addView(label("The server URL, token and last session are remembered between launches."), matchWrap(0));

    ScrollView settingsScroll = new ScrollView(this);
    settingsScroll.addView(settingsPanel);

    // ---- About page: who made it, then the legal bits ----
    aboutPanel = buildAbout();
    ScrollView aboutScroll = new ScrollView(this);
    aboutScroll.addView(aboutPanel);
    restyleScreens();
    panels = new View[] {sessionPanel, connectPanel, nativePanel, jarvisPanel, settingsScroll, aboutScroll};
    for (View panel : panels)
      panelHost.addView(panel, new FrameLayout.LayoutParams(
          FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    content.addView(panelHost, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
    root.addView(content, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

    // ---- drawer + scrim ----
    scrimView = new View(this);
    scrimView.setBackgroundColor(0x99000000);
    scrimView.setVisibility(View.GONE);
    scrimView.setOnClickListener(v -> closeDrawer());
    root.addView(scrimView, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

    // Drawer: brand + where chats run, New chat, Recents, then the other screens.
    drawer = new LinearLayout(this);
    drawer.setOrientation(LinearLayout.VERTICAL);
    drawer.setBackgroundColor(PANEL);
    drawer.setElevation(dp(12));
    drawer.setPadding(dp(16), dp(20), dp(16), dp(16));
    drawer.setClickable(true);  // taps on empty drawer space must not reach the chat behind
    TextView brandView = new TextView(this);
    brandView.setText("shaman");
    brandView.setTextColor(CYAN);
    brandView.setTextSize(26);
    brandView.setTypeface(Typeface.DEFAULT_BOLD);
    brandView.setPadding(dp(6), 0, 0, 0);
    drawer.addView(brandView, matchWrap(0));
    drawerConn = new TextView(this);
    drawerConn.setTextSize(12);
    drawerConn.setPadding(dp(6), dp(2), 0, 0);
    drawerConn.setOnClickListener(v -> { selectTab(1); closeDrawer(); });
    drawer.addView(drawerConn, matchWrap(dp(16)));
    Button drawerNew = button("+   New chat", true);
    drawerNew.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    drawerNew.setTypeface(Typeface.DEFAULT_BOLD);
    drawerNew.setOnClickListener(v -> newChat());
    drawer.addView(drawerNew, matchWrap(dp(18)));
    TextView recents = sectionHeader("RECENTS");
    drawer.addView(recents, matchWrap(dp(6)));
    ScrollView sessionsScroll = new ScrollView(this);
    sessionsScroll.addView(sessionsBox);
    drawer.addView(sessionsScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
    View divider = new View(this);
    divider.setBackgroundColor(LINE);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
    dlp.topMargin = dp(8);
    dlp.bottomMargin = dp(6);
    drawer.addView(divider, dlp);
    navViews = new TextView[TAB_NAMES.length];
    String[] icons = {"", "\u21C4", "\u25A4", "\u25C9", "\u2699", "\u24D8"};
    for (int which : new int[] {3, 1, 2, 4, 5}) {  // display order; indexes stay stable
      TextView item = new TextView(this);
      item.setText(icons[which] + "    " + TAB_NAMES[which]);
      item.setTextColor(FG);
      item.setTextSize(15.5f);
      item.setPadding(dp(10), dp(11), dp(10), dp(11));
      pressable(item, box(0, 0, 12));
      item.setOnClickListener(v -> {
        selectTab(which);
        closeDrawer();
      });
      navViews[which] = item;
      drawer.addView(item, matchWrap(dp(2)));
    }
    FrameLayout.LayoutParams drawerLp = new FrameLayout.LayoutParams(dp(300), FrameLayout.LayoutParams.MATCH_PARENT);
    drawerLp.gravity = Gravity.START;
    drawer.setVisibility(View.GONE);
    root.addView(drawer, drawerLp);

    setContentView(root);
    root.requestApplyInsets();
    nativeMode = "native".equals(prefs.getString("backend", "server"));
    sessionId = prefs.getString(sessionPref(), "");
    if (!sessionId.isEmpty()) {
      setChatTitle("Chat");
      loadSessionSettings();
    }
    selectTab(0);
    setConn(0);
    clearTranscript();  // empty state until history (if any) loads
    updateAssistantPill();
    updateWakeToggle();
    updateBubbleToggle();
    updateReconnectToggle();
    handleWakeIntent(getIntent());
    updatePersonalityView();
    if (!sessionId.isEmpty() && autoReconnect) io.execute(this::loadHistory);
    tts = new TextToSpeech(this, status -> {
      if (status != TextToSpeech.SUCCESS) log("tts init failed: " + status);
      else runOnUiThread(this::applyVoice);
    });
    tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
      // A reply is spoken in chunks; only the last ("…-end") returns to idle, or the wake loop
      // would re-arm between chunks and hear our own voice.
      @Override public void onStart(String id) { setVoiceState(3); }
      @Override public void onDone(String id) { if (id.endsWith("-end")) setVoiceState(0); }
      @Override public void onError(String id) { DebugLog.i("tts", "error on " + id); setVoiceState(0); }
    });
    speech = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
    speech.setRecognitionListener(new android.speech.RecognitionListener() {
      // The start beep has played by now: give the user their sound back.
      @Override public void onReadyForSpeech(Bundle params) { anim.postDelayed(() -> muteListening(false), 400); }
      @Override public void onBeginningOfSpeech() {}
      @Override public void onRmsChanged(float rmsdB) {
        lastRms = Math.max(0.05f, Math.min(1f, (rmsdB + 2f) / 12f));
      }
      @Override public void onBufferReceived(byte[] buffer) {}
      @Override public void onEndOfSpeech() {}
      @Override public void onError(int error) {
        if (listenMode == 1 && wakeMode) {
          anim.postDelayed(MainActivity.this::listenForWake, 1200);  // stay armed, stay muted
          return;
        }
        setVoiceState(0);
        DebugLog.i("stt", "error " + error);
        jarvisStatus.setText(sttError(error));
      }
      @Override public void onResults(Bundle results) {
        java.util.ArrayList<String> heard =
            results.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
        if (heard == null || heard.isEmpty()) { setVoiceState(0); return; }
        String text = heard.get(0);
        if (listenMode == 1) {
          String rest = Wake.after(heard, wakePhrase());
          if (rest != null) wakeContinuation(rest);
          else if (wakeMode) anim.postDelayed(MainActivity.this::listenForWake, 500);
          return;
        }
        jarvisStatus.setText("you: " + text);
        echo(userEcho, text, MUTED, 2500);
        setVoiceState(2);
        capture();
        io.execute(() -> sendMessage(text));
      }
      @Override public void onPartialResults(Bundle partial) {
        java.util.ArrayList<String> h =
            partial.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
        if (h == null || h.isEmpty()) return;
        String text = h.get(0);
        // Wake words are matched on the final result only: a partial ends at the wake word,
        // before the command has been said.
        if (listenMode == 1) {
          liveEcho(userEcho, text, MUTED);
        } else {
          jarvisStatus.setText(text);
        }
      }
      @Override public void onEvent(int eventType, Bundle params) {}
    });
  }

  @Override
  protected void onDestroy() {
    if (tts != null) tts.shutdown();
    super.onDestroy();
  }

  @Override
  protected void onPause() {
    // Hand the mic to the bubble now, while still visible: Android 14+ won't let it start
    // listening once the app is in the background.
    if (!sessionId.isEmpty()) tellBubble("resume");
    muteListening(false);
    if (speech != null && listenMode == 1) {
      speech.cancel();
      setVoiceState(0);
    }
    super.onPause();
  }

  private boolean bubbleOn() { return getSharedPreferences("shaman", MODE_PRIVATE).getBoolean("bubble", false); }

  /** One microphone: the bubble pauses while the app is in front and listens again when it leaves. */
  private void tellBubble(String action) {
    if (!bubbleOn()) return;
    try {
      Intent i = new Intent(this, OverlayService.class).setAction(action);
      if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
      else startService(i);
    } catch (Exception e) {
      DebugLog.e("bubble", "cannot " + action, e);
    }
  }


  @Override
  protected void onResume() {
    super.onResume();
    tellBubble("pause");
    if (pendingBubble && android.provider.Settings.canDrawOverlays(this)) {
      pendingBubble = false;
      setBubble(true);
    }
    updateBubbleToggle();
  }

  @Override
  public void onBackPressed() {
    if (drawer.getVisibility() == View.VISIBLE) {
      closeDrawer();
      return;
    }
    if (panels != null && panels[0].getVisibility() != View.VISIBLE) {  // other screens go back to the chat
      selectTab(0);
      return;
    }
    super.onBackPressed();
  }

  private void toggleDrawer() {
    if (drawer.getVisibility() == View.VISIBLE) closeDrawer();
    else openDrawer();
  }

  private void openDrawer() {
    capture();
    quietList = true;
    io.execute(this::listSessions);
    drawer.setVisibility(View.VISIBLE);
    drawer.setTranslationX(drawer.getWidth() > 0 ? -drawer.getWidth() : -dp(280));
    drawer.animate().translationX(0).setDuration(180).start();
    scrimView.setVisibility(View.VISIBLE);
    scrimView.setAlpha(0f);
    scrimView.animate().alpha(1f).setDuration(180).start();
  }

  private void closeDrawer() {
    drawer.animate().translationX(-(drawer.getWidth() > 0 ? drawer.getWidth() : dp(280))).setDuration(160)
        .withEndAction(() -> drawer.setVisibility(View.GONE)).start();
    scrimView.animate().alpha(0f).setDuration(160)
        .withEndAction(() -> scrimView.setVisibility(View.GONE)).start();
  }


  // ---- screens: cards and grouped settings ---------------------------------------

  private LinearLayout card() {
    LinearLayout c = new LinearLayout(this);
    c.setOrientation(LinearLayout.VERTICAL);
    c.setBackground(box(PANEL, LINE, 16));
    c.setPadding(dp(16), dp(14), dp(16), dp(14));
    return c;
  }

  private static boolean isHeader(View v) {
    if (!(v instanceof TextView) || v instanceof Button || v instanceof EditText) return false;
    String t = ((TextView) v).getText().toString();
    return !t.isEmpty() && t.length() < 32 && t.equals(t.toUpperCase(java.util.Locale.ROOT)) && t.matches(".*[A-Z].*");
  }

  /**
   * Regroup a flat settings column (HEADER, rows, notes, HEADER, ...) into a header + card per
   * section, and give tappable rows a full-width touch target. Views keep their listeners and
   * update functions; only their parent and styling change.
   */
  private void cardify(LinearLayout panel) {
    java.util.List<View> kids = new java.util.ArrayList<>();
    for (int i = 0; i < panel.getChildCount(); i++) kids.add(panel.getChildAt(i));
    panel.removeAllViews();
    LinearLayout current = null;
    for (View v : kids) {
      if (isHeader(v)) {
        LinearLayout.LayoutParams hl = matchWrap(dp(8));
        hl.topMargin = panel.getChildCount() == 0 ? 0 : dp(14);
        panel.addView(sectionHeader(((TextView) v).getText().toString()), hl);
        current = card();
        panel.addView(current, matchWrap(0));
        continue;
      }
      if (current == null) {
        current = card();
        panel.addView(current, matchWrap(0));
      }
      if (v instanceof TextView && !(v instanceof Button) && !(v instanceof EditText) && v.hasOnClickListeners()) {
        TextView t = (TextView) v;
        t.setTextColor(FG);
        t.setTextSize(15.5f);
        t.setPadding(dp(4), dp(12), dp(4), dp(12));
        pressable(t, box(0, 0, 10));
      }
      LinearLayout.LayoutParams lp = matchWrap(dp(4));
      current.addView(v, lp);
    }
  }

  private void restyleScreens() {
    settingsPanel.setPadding(0, dp(4), 0, dp(24));
    cardify(settingsPanel);
    // Connections: the shaman server today, this phone (native) next.
    java.util.List<View> kids = new java.util.ArrayList<>();
    for (int i = 0; i < connectPanel.getChildCount(); i++) kids.add(connectPanel.getChildAt(i));
    connectPanel.removeAllViews();
    connectPanel.addView(sectionHeader("SHAMAN SERVER"), matchWrap(dp(8)));
    LinearLayout server = card();
    for (View v : kids) server.addView(v);
    TextView pairHint = label("Run  shaman serve --pair=app  on your computer or in Termux, then open the pairing link on this phone.");
    pairHint.setPadding(0, dp(10), 0, 0);
    server.addView(pairHint);
    connectPanel.addView(server, matchWrap(dp(18)));
    connectPanel.addView(sectionHeader("ON THIS PHONE · BETA"), matchWrap(dp(8)));
    LinearLayout local = card();
    TextView lt = new TextView(this);
    lt.setText("Native shaman");
    lt.setTextColor(FG);
    lt.setTextSize(15.5f);
    lt.setTypeface(Typeface.DEFAULT_BOLD);
    local.addView(lt);
    TextView ld = label("Run the agent right here with your own API key: no computer or server needed. "
        + "It works in a private Projects folder inside the app and asks before editing files or running commands.");
    ld.setPadding(0, dp(4), 0, dp(10));
    local.addView(ld);
    android.content.SharedPreferences kp = getSharedPreferences("shaman", MODE_PRIVATE);
    for (String[] k : NATIVE_KEYS) {
      EditText key = new EditText(this);
      key.setHint(k[0] + " API key");
      key.setSingleLine(true);
      key.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
      key.setText(SecureStore.get(kp, "key_" + k[1]));
      key.setTextColor(FG);
      key.setHintTextColor(MUTED);
      key.setTextSize(14);
      key.setBackground(box(BG, LINE, 10));
      key.setPadding(dp(12), dp(10), dp(12), dp(10));
      key.setOnFocusChangeListener((v, focused) -> {
        if (focused) return;
        String val = key.getText().toString().trim();
        if (val.equals(SecureStore.get(kp, "key_" + k[1]))) return;
        SecureStore.put(kp, "key_" + k[1], val);
        engineReady = false;  // restart with the new keys on next use
      });
      local.addView(key, matchWrap(dp(8)));
    }
    TextView keyHint = label("Keys stay on this phone, encrypted. OpenRouter alone covers most models.");
    keyHint.setPadding(0, dp(8), 0, dp(10));
    local.addView(keyHint);
    usePhoneButton = button("Use this phone", true);
    useServerButton = button("Use the server", false);
    usePhoneButton.setOnClickListener(v -> {
      View f = getCurrentFocus();
      if (f != null) f.clearFocus();  // save a key still being typed
      setBackend(true);
      selectTab(0);
    });
    useServerButton.setOnClickListener(v -> {
      setBackend(false);
      selectTab(0);
    });
    local.addView(usePhoneButton, matchWrap(0));
    local.addView(useServerButton, matchWrap(dp(8)));
    updateBackendButtons();
    connectPanel.addView(local, matchWrap(0));
  }

  private String appVersion() {
    try {
      return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
    } catch (Exception e) {
      return "0.1.0";
    }
  }

  private TextView para(String text) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(FG);
    t.setTextSize(14);
    t.setLineSpacing(0, 1.2f);
    return t;
  }

  private LinearLayout buildAbout() {
    LinearLayout a = new LinearLayout(this);
    a.setOrientation(LinearLayout.VERTICAL);
    a.setPadding(0, dp(4), 0, dp(28));
    // hero
    LinearLayout hero = card();
    hero.setGravity(Gravity.CENTER_HORIZONTAL);
    TextView mark = new TextView(this);
    mark.setText("◆");
    mark.setTextSize(26);
    mark.setTextColor(CYAN);
    mark.setGravity(Gravity.CENTER);
    mark.setBackground(box(0, CYAN, 999));
    hero.addView(mark, new LinearLayout.LayoutParams(dp(60), dp(60)));
    TextView name = new TextView(this);
    name.setText("shaman mobile");
    name.setTextColor(FG);
    name.setTextSize(22);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    name.setPadding(0, dp(12), 0, 0);
    hero.addView(name);
    TextView ver = label("Version " + appVersion() + " · pre-alpha");
    hero.addView(ver);
    TextView by = new TextView(this);
    by.setText("Created by Nikolas Chambers");
    by.setTextColor(CYAN);
    by.setTextSize(15);
    by.setTypeface(Typeface.DEFAULT_BOLD);
    by.setPadding(0, dp(14), 0, dp(2));
    hero.addView(by);
    TextView tag = label("A phone client for the shaman coding agent, built on the same C++ core.");
    tag.setGravity(Gravity.CENTER);
    hero.addView(tag);
    a.addView(hero, matchWrap(dp(18)));
    // links
    a.addView(sectionHeader("PROJECT"), matchWrap(dp(8)));
    LinearLayout links = card();
    String[][] rows = {
        {"shaman mobile on GitHub", "https://github.com/nikolas-chambers/shaman-mobile"},
        {"shaman (the agent) on GitHub", "https://github.com/nikolas-chambers/shaman-cli"},
        {"Report a problem", "https://github.com/nikolas-chambers/shaman-mobile/issues"}};
    for (String[] r : rows) {
      TextView t = new TextView(this);
      t.setText(r[0] + "  ↗");
      t.setTextColor(FG);
      t.setTextSize(15);
      t.setPadding(dp(4), dp(11), dp(4), dp(11));
      pressable(t, box(0, 0, 10));
      t.setOnClickListener(v -> {
        try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(r[1]))); } catch (Exception ignored) {}
      });
      links.addView(t);
    }
    a.addView(links, matchWrap(dp(18)));
    // support
    a.addView(sectionHeader("SUPPORT THE WORK"), matchWrap(dp(8)));
    LinearLayout support = card();
    support.addView(para("If shaman saved you time, you can chip in toward dog food, gas and more building hours."));
    TextView handles = label("Venmo · Cash App · PayPal: NikAndRigatoni");
    handles.setPadding(0, dp(8), 0, 0);
    support.addView(handles);
    a.addView(support, matchWrap(dp(18)));
    // legal
    a.addView(sectionHeader("LEGAL"), matchWrap(dp(8)));
    LinearLayout legal = card();
    String[][] sections = {
        {"Copyright", "© 2026 Nikolas Chambers. shaman mobile is open source under the MIT License."},
        {"Privacy", "No accounts, analytics, ads or tracking. Your server address and token stay on this phone "
            + "(the token is encrypted with the Android Keystore). What you type or say goes only to the shaman "
            + "server you connect to, and from there to the model providers you set up. Speech recognition and "
            + "text-to-speech use your phone's system services under their own terms. Debug builds also write a "
            + "log to Download/nikc/shaman-mobile/logs."},
        {"No warranty", "The software is provided “as is”, without warranty of any kind. AI output can be "
            + "wrong or unsafe: review changes and commands before you approve them. You are responsible for what "
            + "runs on your machines and for your API usage and costs."},
        {"Trademarks", "Claude, GPT, Gemini and other model and company names are trademarks of their owners. "
            + "shaman is independent and is not affiliated with or endorsed by any model provider."},
        {"Open-source notices", "• nlohmann/json · MIT · © Niels Lohmann\n"
            + "• LLVM libc++ · Apache-2.0 with LLVM Exceptions\n"
            + "• shaman core · MIT · © Nikolas Chambers\n"
            + "• Model metadata derived from Models.dev"}};
    for (int i = 0; i < sections.length; i++) {
      TextView h = new TextView(this);
      h.setText(sections[i][0]);
      h.setTextColor(FG);
      h.setTextSize(14.5f);
      h.setTypeface(Typeface.DEFAULT_BOLD);
      h.setPadding(0, i == 0 ? 0 : dp(14), 0, dp(4));
      legal.addView(h);
      TextView b = label(sections[i][1]);
      b.setTextSize(13);
      b.setLineSpacing(0, 1.2f);
      legal.addView(b);
    }
    Button full = button("View MIT License", false);
    full.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
        .setTitle("MIT License").setMessage(MIT_LICENSE).setPositiveButton("Close", null).show());
    LinearLayout.LayoutParams fl = matchWrap(0);
    fl.topMargin = dp(16);
    legal.addView(full, fl);
    a.addView(legal, matchWrap(0));
    return a;
  }

  private static final String MIT_LICENSE = "MIT License\n\nCopyright (c) 2026 Nikolas Chambers\n\nPermission is hereby granted, free of charge, to any person obtaining a copy\nof this software and associated documentation files (the \"Software\"), to deal\nin the Software without restriction, including without limitation the rights\nto use, copy, modify, merge, publish, distribute, sublicense, and/or sell\ncopies of the Software, and to permit persons to whom the Software is\nfurnished to do so, subject to the following conditions:\n\nThe above copyright notice and this permission notice shall be included in all\ncopies or substantial portions of the Software.\n\nTHE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR\nIMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,\nFITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE\nAUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER\nLIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,\nOUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE\nSOFTWARE.";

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
    e.setTextSize(15f);
    e.setBackground(box(PANEL2, 0, 14));
    e.setPadding(dp(14), dp(11), dp(14), dp(11));
    if (android.os.Build.VERSION.SDK_INT >= 26) {
      // keep Samsung Pass / Google autofill from offering to save server URLs and tokens
      e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    }
    return e;
  }

  private Button button(String text, boolean primary) {
    Button b = new Button(this);
    b.setText(text);
    b.setAllCaps(false);
    b.setTextSize(14.5f);
    b.setTextColor(primary ? DARK : FG);
    pressable(b, box(primary ? CYAN : PANEL2, 0, 22));
    b.setPadding(dp(16), dp(10), dp(16), dp(10));
    return b;
  }

  private void selectTab(int which) {
    for (int i = 0; i < panels.length; i++) {
      boolean on = i == which;
      panels[i].setVisibility(on ? View.VISIBLE : View.GONE);
      if (navViews[i] != null) {
        navViews[i].setTextColor(on ? CYAN : FG);
        pressable(navViews[i], box(on ? PANEL2 : 0, 0, 12));
      }
    }
    sectionTitle.setText(which == 0 ? chatTitle : TAB_NAMES[which]);
    connView.setVisibility(which == 0 ? View.VISIBLE : View.GONE);
    newChatButton.setVisibility(which == 0 ? View.VISIBLE : View.GONE);
    if (which == 2 && catalogData == null) loadCatalog();
    if (which == 3 && wakeMode && voiceState == 0) anim.postDelayed(this::startWakeLoop, 300);
    if (which != 3 && listenMode == 1) {
      speech.cancel();
      setVoiceState(0);
    }
  }

  // ---- Jarvis: system recognizer in, TTS out ----

  private static String money(double usd) {
    if (usd <= 0) return "$0.00";
    if (usd < 0.01) return String.format(java.util.Locale.US, "$%.6f", usd);
    if (usd < 1) return String.format(java.util.Locale.US, "$%.4f", usd);
    return String.format(java.util.Locale.US, "$%.2f", usd);
  }

  private TextView echoView() {
    TextView t = new TextView(this);
    t.setTextColor(MUTED);
    t.setTextSize(13.5f);
    t.setGravity(Gravity.CENTER);
    t.setMaxLines(3);
    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
    t.setAlpha(0f);
    return t;
  }

  private void echo(TextView view, String text, int color, long fadeAfterMs) {
    runOnUiThread(() -> {
      view.setText(text);
      view.setTextColor(color);
      view.animate().cancel();
      view.setAlpha(1f);
      view.animate().alpha(0f).setStartDelay(fadeAfterMs).setDuration(1200).start();
    });
  }

  private void liveEcho(TextView view, String text, int color) {
    runOnUiThread(() -> {
      view.animate().cancel();
      view.setAlpha(1f);
      view.setTextColor(color);
      view.setText(text);
    });
  }

  private String wakePhrase() { return customWake.isEmpty() ? "hey " + assistantName.toLowerCase() : customWake; }

  /** Speak markdown as plain text, chunked under TextToSpeech's input limit; a failure never leaves the orb stuck. */
  private void speakReply(String markdown) {
    java.util.List<String> parts = Voice.chunks(Voice.speakable(markdown), TextToSpeech.getMaxSpeechInputLength() - 1);
    if (parts.isEmpty()) { setVoiceState(0); return; }
    for (int i = 0; i < parts.size(); i++) {
      String id = "turn-" + i + (i == parts.size() - 1 ? "-end" : "");
      int r = tts.speak(parts.get(i), i == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, id);
      if (r != TextToSpeech.SUCCESS) {
        DebugLog.i("tts", "speak failed (" + r + ") on chunk " + i);
        setVoiceState(0);
        return;
      }
    }
  }

  private static String sttError(int error) {
    switch (error) {
      case android.speech.SpeechRecognizer.ERROR_NO_MATCH:
      case android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "didn't catch that · tap to try again";
      case android.speech.SpeechRecognizer.ERROR_NETWORK:
      case android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "speech recognition needs the network";
      case android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "microphone permission is off";
      case android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "the microphone is busy · try again";
      case android.speech.SpeechRecognizer.ERROR_AUDIO: return "couldn't record audio";
      default: return "speech error " + error;
    }
  }

  private void updateAssistantPill() {
    if (assistantPill == null) return;
    String name = sessPersonalityName.isEmpty() ? assistantName : sessPersonalityName;
    assistantPill.setText(name.toUpperCase() + " · ALPHA");
  }

  private void updatePersonalityView() {
    if (personalityView == null) return;
    personalityView.setText("\u25C9  " + personalityName + " · " + assistantName + "  (pitch "
        + personaPitch + ", rate " + personaRate + ")"
        + (personalityPrompt.isEmpty() ? "" : "\n" + (personalityPrompt.length() > 60
            ? personalityPrompt.substring(0, 60) + "…" : personalityPrompt)));
  }

  private void personalityDialog() {
    String[] names = new String[PERSONALITIES.length];
    for (int i = 0; i < names.length; i++) names[i] = PERSONALITIES[i][0];
    new android.app.AlertDialog.Builder(this)
        .setTitle("Personality")
        .setItems(names, (d, which) -> {
          if ("Custom".equals(names[which])) {
            customPersonalityDialog();
            return;
          }
          personalityName = PERSONALITIES[which][0];
          personalityPrompt = PERSONALITIES[which][2];
          if (!PERSONALITIES[which][1].isEmpty()) assistantName = PERSONALITIES[which][1];
          personaPitch = Double.parseDouble(PERSONALITIES[which][3]);
          personaRate = Double.parseDouble(PERSONALITIES[which][4]);
          savePersonality();
          updateWakeToggle();
        })
        .setNegativeButton("close", null)
        .show();
  }

  private void customPersonalityDialog() {
    EditText input = field("e.g. answer like a terse SRE, no small talk");
    input.setText("Custom".equals(personalityName) ? personalityPrompt : "");
    new android.app.AlertDialog.Builder(this)
        .setTitle("Custom personality")
        .setView(input)
        .setPositiveButton("save", (d, w) -> {
          personalityPrompt = input.getText().toString().trim();
          personalityName = "Custom";
          personaPitch = 1.0;
          personaRate = 1.0;
          savePersonality();
        })
        .setNegativeButton("cancel", null)
        .show();
  }

  private void savePersonality() {
    getSharedPreferences("shaman", MODE_PRIVATE).edit()
        .putString("personality", personalityName)
        .putString("personality_prompt", personalityPrompt)
        .putString("assistant_name", assistantName)
        .putString("persona_pitch", String.valueOf(personaPitch))
        .putString("persona_rate", String.valueOf(personaRate))
        .apply();
    updateAssistantPill();
    updatePersonalityView();
  }

  private void updateWakeToggle() {
    if (wakeToggleView == null) return;
    wakeToggleView.setText(wakeMode ? "\u25C9  Wake words · on" : "\u25CB  Wake words · off");
    wakePhraseView.setText("\"" + wakePhrase() + "\"  ·  tap to change");
  }

  private void updateReconnectToggle() {
    if (reconnectToggleView == null) return;
    reconnectToggleView.setText(autoReconnect
        ? "\u25C9  Auto-reconnect last session · on" : "\u25CB  Auto-reconnect last session · off");
  }

  private void alert(String title, String message) {
    runOnUiThread(() -> new android.app.AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton("retry", (d, w) -> {
          capture();
          io.execute(this::loadHistory);
        })
        .setNegativeButton("dismiss", null)
        .show());
  }

  private void updateBubbleToggle() {
    if (bubbleToggleView == null) return;
    boolean on = getSharedPreferences("shaman", MODE_PRIVATE).getBoolean("bubble", false);
    bubbleToggleView.setText(on ? "\u25C9  Floating bubble · on" : "\u25CB  Floating bubble · off");
  }

  private void toggleBubble() {
    boolean want = !getSharedPreferences("shaman", MODE_PRIVATE).getBoolean("bubble", false);
    if (want && !android.provider.Settings.canDrawOverlays(this)) {
      pendingBubble = true;
      startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
          android.net.Uri.parse("package:" + getPackageName())));
      return;
    }
    setBubble(want);
  }

  private void setBubble(boolean on) {
    getSharedPreferences("shaman", MODE_PRIVATE).edit().putBoolean("bubble", on).apply();
    Intent service = new Intent(this, OverlayService.class);
    if (on) {
      if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
          != android.content.pm.PackageManager.PERMISSION_GRANTED) {
        pendingBubble = true;
        requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, 7);
        return;
      }
      if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(service);
      else startService(service);
    } else {
      service.setAction("stop");
      startService(service);
    }
    updateBubbleToggle();
  }

  private void wakePhraseDialog() {
    EditText input = field("hey " + assistantName.toLowerCase());
    input.setText(wakePhrase());
    new android.app.AlertDialog.Builder(this)
        .setTitle("Wake words")
        .setView(input)
        .setPositiveButton("save", (d, w) -> {
          String phrase = input.getText().toString().trim().toLowerCase();
          customWake = phrase.isEmpty() || phrase.equals("hey " + assistantName.toLowerCase()) ? "" : phrase;
          getSharedPreferences("shaman", MODE_PRIVATE).edit().putString("wake_phrase", customWake).apply();
          updateWakeToggle();
        })
        .setNegativeButton("cancel", null)
        .show();
  }

  private static final int[] BEEP_STREAMS = {
      android.media.AudioManager.STREAM_MUSIC,
      android.media.AudioManager.STREAM_SYSTEM,
      android.media.AudioManager.STREAM_NOTIFICATION};

  private void muteListening(boolean on) {
    if (audio == null) audio = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
    if (audio == null || on == muted) return;
    // the recognizer beeps on every restart; mute the streams it uses while armed
    for (int stream : BEEP_STREAMS) {
      try {
        audio.adjustStreamVolume(stream,
            on ? android.media.AudioManager.ADJUST_MUTE : android.media.AudioManager.ADJUST_UNMUTE, 0);
      } catch (Exception ignored) {
      }
    }
    muted = on;
  }

  private void startWakeLoop() {
    if (!wakeMode || voiceState != 0 || speech == null) return;
    if (panels == null || panels[3].getVisibility() != View.VISIBLE) return;
    if (sessionId.isEmpty()) {  // nothing to talk to: don't hold the mic open
      jarvisStatus.setText("wake words start once a session is connected");
      return;
    }
    if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
        != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
    listenMode = 1;
    muteListening(true);
    setVoiceState(4);
    jarvisStatus.setText("listening for wake words: \"" + wakePhrase() + "\"");
    listenForWake();
  }

  private void listenForWake() {
    if (!wakeMode || listenMode != 1 || voiceState != 4) return;
    muteListening(true);  // only for the start beep; onReadyForSpeech unmutes
    Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
    speech.startListening(intent);
  }

  private void wakeContinuation(String rest) {
    speech.cancel();
    DebugLog.i("wake", "in-app wake -> \"" + rest + "\"");
    if (!rest.isEmpty()) {
      if (streams > 0 || busyElsewhere) {
        jarvisStatus.setText("still replying · say it after the reply");
        anim.postDelayed(this::listenForWake, 1200);  // stay armed
        return;
      }
      jarvisStatus.setText("you: " + rest);
      echo(userEcho, rest, MUTED, 2500);
      setVoiceState(2);
      capture();
      io.execute(() -> sendMessage(rest));
    } else {
      listenMode = 0;
      startListening();
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    handleWakeIntent(intent);
  }

  /** shaman://connect?url=...&token=...&name=... from `shaman serve --pair=app`: fill in, save, list sessions. */
  private boolean handlePairIntent(Intent intent) {
    android.net.Uri u = intent == null ? null : intent.getData();
    if (u == null || !"shaman".equals(u.getScheme()) || !"connect".equals(u.getHost())) return false;
    intent.setData(null);  // handle once, not again on rotation
    String url = u.getQueryParameter("url"), token = u.getQueryParameter("token"), name = u.getQueryParameter("name");
    if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
      status("pairing link has no valid server url");
      return true;
    }
    if (!url.equals(base())) {  // a session id from another server means nothing here
      sessionId = "";
      setChatTitle("New chat");
      getSharedPreferences("shaman", MODE_PRIVATE).edit().remove(sessionPref()).apply();
    }
    urlField.setText(url);
    tokenField.setText(token == null ? "" : token);
    capture();
    selectTab(1);
    status("paired with " + (name == null || name.isEmpty() ? url : name));
    listSessions();
    return true;
  }

  private void handleWakeIntent(Intent intent) {
    if (handlePairIntent(intent)) return;
    if (intent == null) return;
    String wake = intent.getStringExtra("wake_text");
    if (wake == null) return;
    intent.removeExtra("wake_text");
    if (wake.isEmpty()) { selectTab(3); return; }
    promptField.setText(wake);
    capture();
    if (!sessionId.isEmpty()) io.execute(() -> sendMessage(wake));
    else selectTab(0);
  }

  private void onVoiceTap() {
    if (voiceState == 1 || voiceState == 4) {
      speech.cancel();
      listenMode = 0;
      setVoiceState(0);
      return;
    }
    if (voiceState == 3) {
      if (tts != null) tts.stop();
      setVoiceState(0);
      return;
    }
    if (voiceState == 2) return;  // thinking: disabled
    if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, 7);
      return;
    }
    startListening();
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
    super.onRequestPermissionsResult(code, perms, results);
    boolean granted = code == 7 && results.length > 0
        && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
    if (granted && pendingBubble) {
      pendingBubble = false;
      setBubble(true);
    } else if (granted && pendingWakePermission) startWakeLoop();
    else if (granted) startListening();
    else if (code == 7) jarvisStatus.setText("microphone permission is needed to listen");
    pendingWakePermission = false;
  }

  private void startListening() {
    muteListening(true);  // only for the start beep; onReadyForSpeech unmutes
    Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
    speech.startListening(intent);
    setVoiceState(1);
    jarvisStatus.setText("listening…");
  }

  private void setVoiceState(int state) {
    voiceState = state;
    if (state != 4) muteListening(false);
    runOnUiThread(() -> {
      switch (state) {
        case 1 -> {
          orb.setText("Listening");
          orb.setBackground(box(AMBER, 0, 999));
          orb.setTextColor(DARK);
          orb.setEnabled(true);
          wave.setColor(AMBER);
          anim.removeCallbacks(pulse);
          anim.post(pulse);
        }
        case 2 -> {
          orb.setText("Thinking");
          orb.setBackground(box(PANEL2, LINE, 999));
          orb.setTextColor(MUTED);
          orb.setEnabled(false);
          wave.setColor(MUTED);
          anim.removeCallbacks(pulse);
          wave.reset();
        }
        case 3 -> {
          orb.setText("Speaking");
          orb.setBackground(box(GREEN, 0, 999));
          orb.setTextColor(DARK);
          orb.setEnabled(true);
          wave.setColor(GREEN);
          anim.removeCallbacks(pulse);
          anim.post(pulse);
        }
        case 4 -> {
          orb.setText(wakePhrase());
          orb.setBackground(box(0xFF082F36, CYAN, 999));
          orb.setTextColor(CYAN);
          orb.setEnabled(true);
          wave.setColor(CYAN);
          anim.removeCallbacks(pulse);
          wave.reset();
        }
        default -> {
          orb.setText("Speak");
          orb.setBackground(box(CYAN, 0, 999));
          orb.setTextColor(DARK);
          orb.setEnabled(true);
          wave.setColor(CYAN);
          anim.removeCallbacks(pulse);
          wave.reset();
          if (wakeMode && listenMode == 0) anim.postDelayed(this::startWakeLoop, 700);
        }
      }
    });
  }

  private final Runnable pulse = new Runnable() {
    private double t;

    @Override
    public void run() {
      if (voiceState == 1) {
        t += 0.22;
        // real mic level when the recognizer reports it, plus a floor so it always moves
        float floor = 0.16f + 0.1f * (float) Math.abs(Math.sin(t));
        wave.push(Math.max(lastRms, floor));
        lastRms *= 0.75f;  // decay back to the floor after a loud syllable
      } else if (voiceState == 3) {
        t += 0.35;  // the assistant's speech: a lively synthetic wave
        float level = (float) (0.35 + 0.3 * Math.abs(Math.sin(t)) + 0.2 * Math.abs(Math.sin(t * 2.7)));
        wave.push(level);
      } else {
        return;
      }
      anim.postDelayed(this, 70);
    }
  };

  private void loadCatalog() {
    io.execute(() -> {
      try {
        org.json.JSONArray providers = new org.json.JSONArray(NativeCore.catalog(curatedJson));
        runOnUiThread(() -> {
          catalogData = providers;
          renderCatalog("");
        });
      } catch (Throwable t) {
        log("catalog: " + t);
        String detail = NativeCore.loadError().isEmpty() ? t.toString() : NativeCore.loadError();
        runOnUiThread(() -> {
          modelsBox.removeAllViews();
          modelsBox.addView(label("native core unavailable\n\n" + detail));
        });
      }
    });
  }

  /** Provider cards with one row per model; every word of `filter` must match provider or model. */
  private void renderCatalog(String filter) {
    if (catalogData == null || modelsBox == null) return;
    String[] words = filter.trim().toLowerCase(java.util.Locale.ROOT).split("\\s+");
    modelsBox.removeAllViews();
    int shown = 0;
    for (int i = 0; i < catalogData.length(); i++) {
      org.json.JSONObject p = catalogData.optJSONObject(i);
      if (p == null) continue;
      String pname = p.optString("name"), pid = p.optString("id");
      org.json.JSONArray ms = p.optJSONArray("models");
      LinearLayout card = card();
      TextView head = new TextView(this);
      head.setText(pname);
      head.setTextColor(FG);
      head.setTextSize(15);
      head.setTypeface(Typeface.DEFAULT_BOLD);
      card.addView(head);
      int rows = 0;
      for (int j = 0; ms != null && j < ms.length() && rows < 200; j++) {
        org.json.JSONObject m = ms.optJSONObject(j);
        if (m == null) continue;
        String id = m.optString("id"), hay = (pid + " " + pname + " " + id).toLowerCase(java.util.Locale.ROOT);
        boolean ok = true;
        for (String w : words) if (!w.isEmpty() && !hay.contains(w)) { ok = false; break; }
        if (!ok) continue;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(7), 0, dp(7));
        TextView mid = new TextView(this);
        mid.setText(id);
        mid.setTextColor(FG);
        mid.setTextSize(13);
        mid.setSingleLine(true);
        mid.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView meta = new TextView(this);
        boolean free = m.optBoolean("free");
        String price = free ? "free" : m.optDouble("costInput", 0) > 0
            ? "$" + trimNum(m.optDouble("costInput")) + "/$" + trimNum(m.optDouble("costOutput")) : "";
        meta.setText((m.optLong("context") > 0 ? m.optLong("context") / 1000 + "k" : "") + (price.isEmpty() ? "" : "  " + price));
        meta.setTextColor(free ? GREEN : MUTED);
        meta.setTextSize(12);
        meta.setPadding(dp(8), 0, 0, 0);
        row.addView(meta);
        card.addView(row);
        rows++;
      }
      if (rows == 0) continue;
      head.setText(pname + "  \u00B7  " + rows);
      modelsBox.addView(card, matchWrap(dp(12)));
      shown += rows;
    }
    if (shown == 0) modelsBox.addView(label("No models match."));
  }

  private static String trimNum(double d) {
    return d == Math.rint(d) ? String.valueOf((long) d) : String.format(java.util.Locale.US, "%.2f", d);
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
    capture();
    io.execute(() -> sendMessage(text));  // never network on the UI thread
  }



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
    DebugLog.i("app", message);
    if (logFile == null) return;
    try (java.io.FileWriter w = new java.io.FileWriter(logFile, true)) {
      w.write(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
          + "  " + message + '\n');
    } catch (Exception ignored) {
    }
  }

  // ---- server client --------------------------------------------------------

  private void toggleVoice() {
    speakReplies = !speakReplies;
    updateVoiceToggle();
    if (!speakReplies && tts != null) tts.stop();
  }

  // ---- Voice choice ----

  /** Installed voices for the phone's language, labelled Female/Male/Voice N. */
  private java.util.List<Voices.Choice> voiceChoices() {
    java.util.List<String[]> raw = new java.util.ArrayList<>();
    java.util.Set<android.speech.tts.Voice> all = null;
    try { all = tts == null ? null : tts.getVoices(); } catch (RuntimeException e) { DebugLog.e("tts", "getVoices", e); }
    if (all != null)
      for (android.speech.tts.Voice v : all) {
        if (v.getFeatures() != null && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
        raw.add(new String[] {v.getName(), v.getLocale().toLanguageTag(), v.isNetworkConnectionRequired() ? "online" : "local"});
      }
    return Voices.label(raw, java.util.Locale.getDefault().getLanguage());
  }

  private android.speech.tts.Voice findVoice(String name) {
    try {
      if (tts != null && tts.getVoices() != null)
        for (android.speech.tts.Voice v : tts.getVoices()) if (v.getName().equals(name)) return v;
    } catch (RuntimeException ignored) {}
    return null;
  }

  /** Apply the saved voice and pitch; an uninstalled saved voice falls back to the engine default. */
  private void applyVoice() {
    if (tts == null) return;
    android.content.SharedPreferences p = getSharedPreferences("shaman", MODE_PRIVATE);
    android.speech.tts.Voice v = findVoice(p.getString("tts_voice", ""));
    if (v != null) tts.setVoice(v);
    tts.setPitch(Voices.PITCHES[Math.max(0, Math.min(Voices.PITCHES.length - 1, p.getInt("tts_pitch", 1)))]);
    updateVoicePick();
  }

  private void updateVoicePick() {
    android.content.SharedPreferences p = getSharedPreferences("shaman", MODE_PRIVATE);
    String saved = p.getString("tts_voice", ""), label = "Default";
    for (Voices.Choice c : saved.isEmpty() || tts == null ? java.util.Collections.<Voices.Choice>emptyList() : voiceChoices())
      if (c.name.equals(saved)) label = c.label;
    if (voicePickView != null) voicePickView.setText("\uD83D\uDDE3  Voice · " + label + "  \u25B8");
    if (pitchView != null) pitchView.setText("\uD83C\uDFB5  Pitch · " + Voices.PITCH_NAMES[Math.max(0, Math.min(2, p.getInt("tts_pitch", 1)))]);
  }

  private void pickVoice() {
    java.util.List<Voices.Choice> choices = voiceChoices();
    if (choices.isEmpty()) {
      new android.app.AlertDialog.Builder(this)
          .setTitle("No voices found")
          .setMessage("Your text-to-speech engine has no voices for this language yet. Install some, then come back.")
          .setPositiveButton("Install voices", (d, w) -> installVoices())
          .setNegativeButton("Cancel", null).show();
      return;
    }
    String saved = getSharedPreferences("shaman", MODE_PRIVATE).getString("tts_voice", "");
    String[] labels = new String[choices.size()];
    int checked = -1;
    for (int i = 0; i < labels.length; i++) {
      labels[i] = choices.get(i).label;
      if (choices.get(i).name.equals(saved)) checked = i;
    }
    final int[] pick = {checked};
    new android.app.AlertDialog.Builder(this)
        .setTitle("Voice")
        .setSingleChoiceItems(labels, checked, (d, i) -> {  // preview on tap
          pick[0] = i;
          android.speech.tts.Voice v = findVoice(choices.get(i).name);
          if (v != null && tts != null) {
            tts.setVoice(v);
            tts.speak("Hi, I'm " + assistantName + ".", TextToSpeech.QUEUE_FLUSH, null, "preview");
          }
        })
        .setPositiveButton("Use", (d, w) -> {
          if (pick[0] >= 0) getSharedPreferences("shaman", MODE_PRIVATE).edit().putString("tts_voice", choices.get(pick[0]).name).apply();
          applyVoice();
        })
        .setNegativeButton("Cancel", (d, w) -> applyVoice())
        .setNeutralButton("More voices", (d, w) -> { applyVoice(); installVoices(); })
        .setOnCancelListener(d -> applyVoice())
        .show();
  }

  /** The engine's own voice-data screen (Google TTS lists downloadable voices there). */
  private void installVoices() {
    try {
      startActivity(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA));
    } catch (RuntimeException e) {
      try { startActivity(new Intent("com.android.settings.TTS_SETTINGS")); } catch (RuntimeException ignored) {}
    }
  }

  private void updateVoiceToggle() {
    if (voiceToggleView != null)
      voiceToggleView.setText(speakReplies ? "\uD83D\uDD0A  Voice replies · on" : "\uD83D\uDD07  Voice replies · off");
  }

  private void capture() {
    android.content.SharedPreferences prefs = getSharedPreferences("shaman", MODE_PRIVATE);
    prefs.edit().putString("url", reqUrl = base()).apply();
    SecureStore.put(prefs, "token", reqToken = tokenField.getText().toString().trim());
    reqUrl = base();
    reqToken = tokenField.getText().toString().trim();
  }

  private long requestSeq;

  private void busy(Button b, boolean working) {
    b.setEnabled(!working);
    if (!working) return;
    String host = reqUrl.isEmpty() ? base() : reqUrl;
    status("connecting to " + host + "…");
    long seq = ++requestSeq;
    anim.postDelayed(() -> {
      if (seq != requestSeq || b.isEnabled()) return;  // finished meanwhile
      status("still waiting on " + host + " · unreachable host, or the server is waiting for a permission answer");
      append("\n[still waiting on " + host + "]\n", AMBER);
    }, 15000);
  }

  private void status(String text) {
    runOnUiThread(() -> {
      if (connectStatus != null) connectStatus.setText(text);
      android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show();
    });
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
    DebugLog.i("net", method + " " + path);  // never the token
    c.setConnectTimeout(5000);
    // A streamed message can run long; everything else should fail fast.
    c.setReadTimeout(path.contains("/message") ? 600000 : 20000);
    String token = reqUrl.isEmpty() ? tokenField.getText().toString().trim() : reqToken;
    if (!token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
    if (!"GET".equals(method)) {
      c.setDoOutput(true);
      c.setRequestProperty("Content-Type", "application/json");
    }
    return c;
  }

  private String loadCuratedDb() {
    try (java.io.InputStream in = getAssets().open("models.json")) {
      return readAll(in);
    } catch (Exception e) {
      log("no bundled model DB: " + e);
      return "";
    }
  }

  private static String readAll(InputStream in) throws Exception {
    if (in == null) return "";
    StringBuilder sb = new StringBuilder();
    BufferedReader r = new BufferedReader(new InputStreamReader(in));
    for (String line; (line = r.readLine()) != null; ) sb.append(line).append('\n');
    return sb.toString();
  }

  private void listSessions() {
    if (nativeMode) {
      try {
        if (!ensureEngine()) return;
        JSONArray arr = new JSONArray(NativeEngine.sessions());
        runOnUiThread(() -> renderRecents(arr));
        setConn(1);
      } catch (Exception e) {
        log("native sessions: " + e);
      } finally {
        quietList = false;
        runOnUiThread(() -> listButton.setEnabled(true));
      }
      return;
    }
    try {
      HttpURLConnection c = open("/session", "GET");
      int code = c.getResponseCode();
      String body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
      if (code >= 400) {
        setConn(2);
        if (!quietList) show("HTTP " + code + ": " + body);
        return;
      }
      JSONArray arr = new JSONArray(body);
      runOnUiThread(() -> renderRecents(arr));
      setConn(1);
      if (!quietList) status("connected \u00B7 " + arr.length() + " chat(s)");
    } catch (Exception e) {
      log("error: " + e);
      setConn(2);
      if (quietList) return;  // a background refresh must not wipe the chat with an error
      show("error: " + e);
      status(e.getClass().getSimpleName() + ": " + e.getMessage() + "  ("
          + (reqUrl.isEmpty() ? base() : reqUrl) + ")");
    } finally {
      quietList = false;
      runOnUiThread(() -> listButton.setEnabled(true));
    }
  }

  private void renderRecents(JSONArray arr) {
        sessionsBox.removeAllViews();
        if (arr.length() == 0) {
          TextView none = label("No chats yet. Start one above.");
          none.setPadding(dp(6), dp(8), 0, 0);
          sessionsBox.addView(none);
          return;
        }
        for (int i = 0; i < arr.length(); i++) {
          JSONObject s = arr.optJSONObject(i);
          String id = s.optString("id");
          String title = cleanTitle(s.optString("title"));
          LinearLayout row = new LinearLayout(this);
          row.setOrientation(LinearLayout.HORIZONTAL);
          row.setGravity(Gravity.CENTER_VERTICAL);
          row.setPadding(dp(10), dp(10), dp(10), dp(10));
          TextView name = new TextView(this);
          name.setText(title);
          name.setTextColor(FG);
          name.setTextSize(14.5f);
          name.setSingleLine(true);
          name.setEllipsize(android.text.TextUtils.TruncateAt.END);
          row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
          TextView when = new TextView(this);
          when.setText(ago(s.optLong("updated", 0)));
          when.setTextColor(MUTED);
          when.setTextSize(11.5f);
          when.setPadding(dp(8), 0, 0, 0);
          row.addView(when);
          pressable(row, box(id.equals(sessionId) ? PANEL2 : 0, 0, 12));
          row.setOnClickListener(v -> {
            pick(id, title);
            closeDrawerIfOpen();
          });
          row.setOnLongClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            chatMenu(id, title);
            return true;
          });
          sessionsBox.addView(row, matchWrap(dp(2)));
        }
  }

  /** Long-press on a chat in Recents: rename or delete it (server and phone chats alike). */
  private void chatMenu(String id, String title) {
    new android.app.AlertDialog.Builder(this)
        .setTitle(title)
        .setItems(new String[] {"Rename", "Delete"}, (d, which) -> {
          if (which == 0) renameChat(id, title);
          else confirmDelete(id, title);
        })
        .show();
  }

  private void renameChat(String id, String title) {
    EditText in = new EditText(this);
    in.setText(title);
    in.setSelectAllOnFocus(true);
    in.setSingleLine(true);
    new android.app.AlertDialog.Builder(this)
        .setTitle("Rename chat")
        .setView(in)
        .setPositiveButton("Save", (d, w) -> {
          String t = in.getText().toString().trim();
          if (t.isEmpty()) return;
          io.execute(() -> {
            String err = "";
            try {
              if (nativeMode) {
                err = NativeEngine.rename(id, t);
              } else {
                HttpURLConnection c = open("/session/" + id + "/title", "POST");
                try (OutputStream out = c.getOutputStream()) {
                  out.write(new JSONObject().put("title", t).toString().getBytes());
                }
                if (c.getResponseCode() >= 400) err = "HTTP " + c.getResponseCode();
              }
            } catch (Exception e) {
              err = e.getMessage();
            }
            if (!err.isEmpty()) { status("rename failed: " + err); return; }
            if (id.equals(sessionId)) setChatTitle(t);
            quietList = true;
            listSessions();
          });
        })
        .setNegativeButton("Cancel", null)
        .show();
  }

  private void confirmDelete(String id, String title) {
    new android.app.AlertDialog.Builder(this)
        .setTitle("Delete chat?")
        .setMessage("\u201C" + title + "\u201D and its messages will be removed for good.")
        .setPositiveButton("Delete", (d, w) -> io.execute(() -> {
          String err = "";
          try {
            if (nativeMode) {
              err = NativeEngine.remove(id);
            } else {
              HttpURLConnection c = open("/session/" + id, "DELETE");
              int code = c.getResponseCode();
              if (code == 409) err = "it is still running";
              else if (code >= 400) err = "HTTP " + code;
            }
          } catch (Exception e) {
            err = e.getMessage();
          }
          if (!err.isEmpty()) { status("delete failed: " + err); return; }
          if (id.equals(sessionId)) {
            sessionId = "";
            getSharedPreferences("shaman", MODE_PRIVATE).edit().remove(sessionPref()).apply();
            runOnUiThread(() -> {
              clearTranscript();
              setChatTitle("New chat");
            });
          }
          quietList = true;
          listSessions();
        }))
        .setNegativeButton("Cancel", null)
        .show();
  }

  // ---- native shaman --------------------------------------------------------------

  private String sessionPref() { return nativeMode ? "native_session" : "session"; }

  /** "KEY=value" lines for the engine from the keys saved on the Connections screen. */
  private String nativeEnv() {
    android.content.SharedPreferences p = getSharedPreferences("shaman", MODE_PRIVATE);
    StringBuilder env = new StringBuilder();
    for (String[] k : NATIVE_KEYS) env.append(k[1]).append('=').append(SecureStore.get(p, "key_" + k[1])).append('\n');
    return env.toString();
  }

  private boolean hasNativeKey() {
    android.content.SharedPreferences p = getSharedPreferences("shaman", MODE_PRIVATE);
    for (String[] k : NATIVE_KEYS) if (!SecureStore.get(p, "key_" + k[1]).isEmpty()) return true;
    return false;
  }

  /** Start the engine once (background thread). False, with a message, if it can't run yet. */
  private synchronized boolean ensureEngine() {
    if (engineReady) return true;
    if (!hasNativeKey()) {
      setConn(2);
      show("Native shaman needs a provider key. Add one under Connections \u2192 On this phone.");
      return false;
    }
    try {
      java.io.File home = new java.io.File(getFilesDir(), "shaman");
      java.io.File work = new java.io.File(getFilesDir(), "workspace");
      String err = NativeEngine.init(home.getAbsolutePath(), work.getAbsolutePath(), nativeEnv());
      if (!err.isEmpty()) {
        setConn(2);
        show("Native shaman could not start: " + err);
        return false;
      }
      engineReady = true;
      setConn(1);
      return true;
    } catch (Throwable t) {
      setConn(2);
      show("Native shaman is unavailable on this build: " + t);
      return false;
    }
  }

  /** Switch where chats run. Each side remembers its own last chat. */
  private void setBackend(boolean phone) {
    nativeMode = phone;
    getSharedPreferences("shaman", MODE_PRIVATE).edit().putString("backend", phone ? "native" : "server").apply();
    sessionId = getSharedPreferences("shaman", MODE_PRIVATE).getString(sessionPref(), "");
    setConn(0);
    setChatTitle(sessionId.isEmpty() ? "New chat" : "Chat");
    clearTranscript();
    sessionsBox.removeAllViews();
    updateBackendButtons();
    capture();
    io.execute(() -> {
      if (!sessionId.isEmpty()) loadHistory();
      quietList = true;
      listSessions();
    });
  }

  private Button useServerButton, usePhoneButton;

  private void updateBackendButtons() {
    if (useServerButton == null) return;
    useServerButton.setText(nativeMode ? "Use the server" : "\u2713  Chats run on the server");
    useServerButton.setEnabled(nativeMode);
    usePhoneButton.setText(nativeMode ? "\u2713  Chats run on this phone" : "Use this phone");
  }

  /** Bridges a native turn to the chat: events render like the server's, prompts wait for taps. */
  private NativeEngine.Callback nativeCallback(StringBuilder reply) {
    return new NativeEngine.Callback() {
      @Override public void event(String type, String json) {
        try {
          onEvent(type, new JSONObject(json), reply);
        } catch (Exception e) {
          log("native event: " + e);
        }
      }

      @Override public String ask(String json) {
        try {
          JSONObject d = new JSONObject(json);
          return waitNative(d.optString("id"), "reject", () -> askPermission(d.optString("id"), d.optString("title")));
        } catch (Exception e) {
          return "reject";
        }
      }

      @Override public String question(String json) {
        try {
          JSONObject d = new JSONObject(json);
          return waitNative(d.optString("id"), "", () -> askQuestion(d));
        } catch (Exception e) {
          return "";
        }
      }
    };
  }

  /** Show a prompt and block the engine's thread until the user answers (10 minutes, then fallback). */
  private String waitNative(String id, String fallback, Runnable show) throws InterruptedException {
    java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
    String[] answer = {fallback};
    nativeWaits.put(id, new Object[] {latch, answer});
    show.run();
    latch.await(10, java.util.concurrent.TimeUnit.MINUTES);
    nativeWaits.remove(id);
    return answer[0];
  }

  private boolean completeNative(String id, String value) {
    Object[] w = nativeWaits.get(id);
    if (w == null) return false;
    ((String[]) w[1])[0] = value;
    ((java.util.concurrent.CountDownLatch) w[0]).countDown();
    return true;
  }

  /** "now", "5m", "3h", "yesterday", "Mon", "Dec 12" from epoch ms. */
  private static String ago(long ms) {
    if (ms <= 0) return "";
    long d = System.currentTimeMillis() - ms;
    if (d < 60_000) return "now";
    if (d < 3_600_000) return (d / 60_000) + "m";
    if (d < 86_400_000) return (d / 3_600_000) + "h";
    if (d < 2 * 86_400_000L) return "yesterday";
    java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(d < 7 * 86_400_000L ? "EEE" : "MMM d", java.util.Locale.getDefault());
    return f.format(new java.util.Date(ms));
  }

  private void pick(String id, String title) {
    sessionId = id;
    loadSessionSettings();
    setChatTitle(cleanTitle(title));
    getSharedPreferences("shaman", MODE_PRIVATE).edit().putString(sessionPref(), id).apply();
    selectTab(0);
    capture();
    io.execute(this::loadHistory);
  }

  private void chooseSessionPersonality() {
    String[] names = new String[PERSONALITIES.length + 1];
    names[0] = "Use global (" + personalityName + ")";
    for (int i = 0; i < PERSONALITIES.length; i++) names[i + 1] = PERSONALITIES[i][0];
    new android.app.AlertDialog.Builder(this)
        .setTitle("Personality for this session")
        .setItems(names, (d, which) -> {
          if (which == 0) {
            sessPersonality = "";
            sessPersonalityPrompt = "";
            sessPersonalityName = "";
            sessPitch = sessRate = 0;
          } else {
            sessPersonality = PERSONALITIES[which - 1][0];
            sessPersonalityPrompt = PERSONALITIES[which - 1][2];
            sessPersonalityName = PERSONALITIES[which - 1][1];
            sessPitch = Double.parseDouble(PERSONALITIES[which - 1][3]);
            sessRate = Double.parseDouble(PERSONALITIES[which - 1][4]);
          }
          saveSessionSetting("personality", sessPersonality);
          saveSessionSetting("personality_prompt", sessPersonalityPrompt);
          saveSessionSetting("personality_name", sessPersonalityName);
          saveSessionSetting("pitch", String.valueOf(sessPitch));
          saveSessionSetting("rate", String.valueOf(sessRate));
          updateSessionSettings();
        }).show();
  }

  private void chooseSessionVoice() {
    String[] options = {"Use global", "On", "Off"};
    new android.app.AlertDialog.Builder(this)
        .setTitle("Voice replies for this session")
        .setItems(options, (d, which) -> {
          sessVoice = which == 0 ? "" : options[which];
          saveSessionSetting("voice", sessVoice);
          updateSessionSettings();
        }).show();
  }

  private void loadSessionSettings() {
    android.content.SharedPreferences prefs = getSharedPreferences("shaman", MODE_PRIVATE);
    sessModel = prefs.getString("s_" + sessionId + "_model", "");
    sessEffort = prefs.getString("s_" + sessionId + "_effort", "");
    sessAgent = prefs.getString("s_" + sessionId + "_agent", "");
    sessPersonality = prefs.getString("s_" + sessionId + "_personality", "");
    sessPersonalityPrompt = prefs.getString("s_" + sessionId + "_personality_prompt", "");
    sessVoice = prefs.getString("s_" + sessionId + "_voice", "");
    sessPersonalityName = prefs.getString("s_" + sessionId + "_personality_name", "");
    sessPitch = Double.parseDouble(prefs.getString("s_" + sessionId + "_pitch", "0"));
    sessRate = Double.parseDouble(prefs.getString("s_" + sessionId + "_rate", "0"));
    updateSessionSettings();
  }

  private void saveSessionSetting(String key, String value) {
    if (sessionId.isEmpty()) return;
    getSharedPreferences("shaman", MODE_PRIVATE).edit().putString("s_" + sessionId + "_" + key, value).apply();
  }

  private void updateSessionSettings() {
    runOnUiThread(() -> {
      if (sessionSettings == null) return;
      updateAssistantPill();
      if (chipModel != null) {
        chipModel.setText(sessModel.isEmpty() ? "model \u00B7 default" : sessModel.replaceFirst("^[^/]+/", ""));
        chipEffort.setText("effort \u00B7 " + (sessEffort.isEmpty() ? "default" : sessEffort));
        chipAgent.setText(sessAgent.isEmpty() ? "agent \u00B7 default" : sessAgent);
      }
      sessionSettings.setText("model: " + (sessModel.isEmpty() ? "default" : sessModel)
          + " · thinking: " + (sessEffort.isEmpty() ? "default" : sessEffort)
          + " · agent: " + (sessAgent.isEmpty() ? "default" : sessAgent)
          + " · personality: " + (sessPersonality.isEmpty() ? "global" : sessPersonality)
          + " · voice: " + (sessVoice.isEmpty() ? "global" : sessVoice));
    });
  }

  private void sessionSettingsDialog() {
    if (sessionId.isEmpty()) {
      status("pick or create a session first");
      return;
    }
    new android.app.AlertDialog.Builder(this)
        .setTitle("Session settings")
        .setItems(new String[] {
            "Model · " + (sessModel.isEmpty() ? "default" : sessModel),
            "Thinking · " + (sessEffort.isEmpty() ? "default" : sessEffort),
            "Agent · " + (sessAgent.isEmpty() ? "default" : sessAgent),
            "Personality · " + (sessPersonality.isEmpty() ? "global" : sessPersonality),
            "Voice replies · " + (sessVoice.isEmpty() ? "global" : sessVoice)}, (dialog, which) -> {
          if (which == 0) chooseModel();
          else if (which == 1) chooseEffort();
          else if (which == 2) chooseAgent();
          else if (which == 3) chooseSessionPersonality();
          else chooseSessionVoice();
        })
        .setNegativeButton("close", null)
        .show();
  }

  private void chooseModel() {
    capture();
    io.execute(() -> {
      try {
        HttpURLConnection c = open("/models", "GET");
        int code = c.getResponseCode();
        String body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
        if (code >= 400) { status("HTTP " + code); return; }
        JSONArray arr = new JSONArray(body);
        if (arr.length() == 0) {  // the server has no provider keys: say so instead of an empty list
          status("the server has no models: run `shaman auth login` (or set an API key) where shaman serve runs");
          return;
        }
        java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        ids.add("default");
        for (int i = 0; i < arr.length(); i++) ids.add(arr.getJSONObject(i).optString("id"));
        runOnUiThread(() -> {
          LinearLayout box = new LinearLayout(this);
          box.setOrientation(LinearLayout.VERTICAL);
          box.setPadding(dp(16), dp(8), dp(16), dp(8));
          EditText search = field("search models");
          box.addView(search, matchWrap(dp(8)));
          android.widget.ListView listView = new android.widget.ListView(this);
          java.util.ArrayList<String> shown = new java.util.ArrayList<>(ids);
          android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
              this, android.R.layout.simple_list_item_1, shown);
          listView.setAdapter(adapter);
          box.addView(listView, new LinearLayout.LayoutParams(
              LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));
          android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
              .setTitle("Model").setView(box).setNegativeButton("close", null).create();
          listView.setOnItemClickListener((parent, view, position, id) -> {
            sessModel = shown.get(position).equals("default") ? "" : shown.get(position);
            saveSessionSetting("model", sessModel);
            updateSessionSettings();
            dialog.dismiss();
          });
          search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void afterTextChanged(android.text.Editable e) {
              // case-insensitive, token-based: every word or number must match, in any order
              String[] tokens = e.toString().trim().toLowerCase().split("\\s+");
              shown.clear();
              for (String mid : ids) {
                String low = mid.toLowerCase();
                boolean all = true;
                for (String t : tokens)
                  if (!t.isEmpty() && !low.contains(t)) { all = false; break; }
                if (all) shown.add(mid);
              }
              adapter.notifyDataSetChanged();
            }
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
          });
          dialog.show();
        });
      } catch (Exception e) {
        status("models error: " + e.getMessage());
      }
    });
  }

  private void chooseEffort() {
    String[] efforts = {"default", "low", "medium", "high", "off"};
    new android.app.AlertDialog.Builder(this)
        .setTitle("Thinking effort")
        .setItems(efforts, (d, which) -> {
          sessEffort = which == 0 ? "" : efforts[which];
          saveSessionSetting("effort", sessEffort);
          updateSessionSettings();
        }).show();
  }

  private void chooseAgent() {
    capture();
    io.execute(() -> {
      try {
        HttpURLConnection c = open("/agents", "GET");
        int code = c.getResponseCode();
        String body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
        if (code >= 400) { status("HTTP " + code); return; }
        JSONArray arr = new JSONArray(body);
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        names.add("default");
        for (int i = 0; i < arr.length(); i++) names.add(arr.getJSONObject(i).optString("name"));
        runOnUiThread(() -> new android.app.AlertDialog.Builder(this)
            .setTitle("Agent")
            .setItems(names.toArray(new String[0]), (d, which) -> {
              sessAgent = which == 0 ? "" : names.get(which);
              saveSessionSetting("agent", sessAgent);
              updateSessionSettings();
            }).show());
      } catch (Exception e) {
        status("agents error: " + e.getMessage());
      }
    });
  }

  /** A permission request as a card in the chat, answered in place. */
  private void askPermission(String id, String title) {
    runOnUiThread(() -> {
      dropEmptyState();
      hideThinking();
      LinearLayout c = card();
      c.setBackground(box(PANEL, AMBER, 16));
      TextView head = sectionHeader("PERMISSION");
      head.setTextColor(AMBER);
      head.setPadding(0, 0, 0, dp(4));
      c.addView(head);
      TextView what = new TextView(this);
      what.setText(title);
      what.setTextColor(FG);
      what.setTextSize(14.5f);
      what.setPadding(0, 0, 0, dp(10));
      c.addView(what);
      LinearLayout row = new LinearLayout(this);
      row.setOrientation(LinearLayout.HORIZONTAL);
      String[][] choices = {{"Allow once", "once"}, {"Always", "always"}, {"Deny", "reject"}};
      for (String[] ch : choices) {
        Button b = button(ch[0], ch[1].equals("once"));
        b.setOnClickListener(v -> {
          v.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
          answerPermission(id, ch[1]);
          c.removeView(row);
          head.setText(ch[1].equals("reject") ? "DENIED" : ch[1].equals("always") ? "ALWAYS ALLOWED" : "ALLOWED ONCE");
          head.setTextColor(ch[1].equals("reject") ? RED : GREEN);
          c.setBackground(box(PANEL, LINE, 16));
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.rightMargin = dp(6);
        row.addView(b, lp);
      }
      c.addView(row);
      LinearLayout.LayoutParams lp = matchWrap(0);
      lp.topMargin = dp(10);
      transcript.addView(c, lp);
      lastView = null;
      transcriptScroll.post(() -> transcriptScroll.fullScroll(View.FOCUS_DOWN));  // always show a request
    });
  }

  /** The agent's question tool: pick option(s), or type an answer when it offers none. Skip sends "". */
  private void askQuestion(JSONObject q) {
    String id = q.optString("id");
    JSONArray opts = q.optJSONArray("options");
    String[] items = new String[opts == null ? 0 : opts.length()];
    for (int i = 0; i < items.length; i++) {
      Object o = opts.opt(i);
      items[i] = o instanceof JSONObject ? ((JSONObject) o).optString("label", o.toString()) : String.valueOf(o);
    }
    boolean multiple = q.optBoolean("multiple");
    runOnUiThread(() -> {
      android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this)
          .setTitle(q.optString("question", "Question"))
          .setCancelable(false)
          .setNegativeButton("Skip", (d, w) -> answerQuestion(id, ""));
      if (items.length == 0) {
        EditText input = new EditText(this);
        b.setView(input).setPositiveButton("Answer", (d, w) -> answerQuestion(id, input.getText().toString().trim()));
      } else if (multiple) {
        boolean[] checked = new boolean[items.length];
        b.setMultiChoiceItems(items, checked, (d, w, on) -> checked[w] = on).setPositiveButton("Answer", (d, w) -> {
          StringBuilder sb = new StringBuilder();
          for (int i = 0; i < items.length; i++) if (checked[i]) sb.append(sb.length() > 0 ? ", " : "").append(items[i]);
          answerQuestion(id, sb.toString());
        });
      } else {
        b.setItems(items, (d, w) -> answerQuestion(id, items[w]));
      }
      b.show();
    });
  }

  private void answerQuestion(String id, String answer) {
    if (completeNative(id, answer)) {
      append("[answer] " + (answer.isEmpty() ? "(skipped)" : answer) + "\n", MUTED);
      return;
    }
    io.execute(() -> {
      try {
        HttpURLConnection c = open("/question/" + id, "POST");
        try (OutputStream out = c.getOutputStream()) {
          out.write(new JSONObject().put("answer", answer).toString().getBytes());
        }
        int code = c.getResponseCode();
        if (code >= 400) status("question HTTP " + code);
        else append("[answer] " + (answer.isEmpty() ? "(skipped)" : answer) + "\n", MUTED);
      } catch (Exception e) {
        status("question error: " + e.getMessage());
      }
    });
  }

  private void answerPermission(String id, String reply) {
    if (completeNative(id, reply)) return;
    io.execute(() -> {
      try {
        HttpURLConnection c = open("/permission/" + id, "POST");
        try (OutputStream out = c.getOutputStream()) {
          out.write(new JSONObject().put("reply", reply).toString().getBytes());
        }
        int code = c.getResponseCode();
        if (code >= 400) status("permission HTTP " + code);
        else append("[permission] " + reply + "\n", MUTED);
      } catch (Exception e) {
        status("permission error: " + e.getMessage());
      }
    });
  }

  private void abortSession() {
    if (sessionId.isEmpty()) return;
    if (nativeMode) {
      NativeEngine.abort(sessionId);
      for (Object[] w : nativeWaits.values()) ((java.util.concurrent.CountDownLatch) w[0]).countDown();  // release prompts
      runOnUiThread(() -> sendMode(streams > 0));
      return;
    }
    try {
      HttpURLConnection c = open("/session/" + sessionId + "/abort", "POST");
      try (OutputStream out = c.getOutputStream()) {
        out.write("{}".getBytes());
      }
      int code = c.getResponseCode();
      append("[stop] HTTP " + code + "\n", MUTED);
    } catch (Exception e) {
      status("stop error: " + e.getMessage());
    } finally {
      busyElsewhere = false;
      streams = 0;
      runOnUiThread(() -> {
        sendButton.setEnabled(true);
        sendMode(false);
      });
      sendNextQueued();
    }
  }

  private void forgetSession(String why) {
    sessionId = "";
    runOnUiThread(() -> {  // wake words need a session
      if (speech != null && listenMode == 1) {
        speech.cancel();
        setVoiceState(0);
      }
    });
    getSharedPreferences("shaman", MODE_PRIVATE).edit().remove(sessionPref()).apply();
    runOnUiThread(() -> {
      setChatTitle("New chat");
      sessionSettings.setText("model: default · thinking: default · agent: default");
      clearTranscript();
      append(why + "\n", AMBER);
    });
    status(why);
  }

  private void loadHistory() {
    if (sessionId.isEmpty()) return;
    if (nativeMode) {
      if (!ensureEngine()) return;
      try {
        JSONObject info = new JSONObject(NativeEngine.session(sessionId));
        if (info.has("error")) { forgetSession("that chat no longer exists on this phone"); return; }
        setChatTitle(cleanTitle(info.optString("title")));
        renderHistory(new JSONArray(NativeEngine.messages(sessionId)));
      } catch (Exception e) {
        status("history error: " + e.getMessage());
      }
      return;
    }
    try {
      HttpURLConnection c = open("/session/" + sessionId + "/message", "GET");
      int code = c.getResponseCode();
      String body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
      if (code == 404) {
        forgetSession("that session no longer exists on the server");
        return;
      }
      if (code >= 400) { show("HTTP " + code + ": " + body); return; }
      JSONArray arr = new JSONArray(body);
      setConn(1);
      boolean running = false;
      try {  // the chat's title for the top bar, and whether a reply is still running on it
        HttpURLConnection t = open("/session/" + sessionId, "GET");
        if (t.getResponseCode() == 200) {
          JSONObject info = new JSONObject(readAll(t.getInputStream()));
          setChatTitle(cleanTitle(info.optString("title")));
          running = info.optBoolean("busy", false);
        }
      } catch (Exception ignored) {}
      if (running && streams == 0 && !following) followRunning(sessionId);
      renderHistory(arr);
    } catch (Exception e) {
      setConn(2);
      log("history: " + e);
      status("history error: " + e.getMessage());
      alert("Could not reconnect", "Session " + sessionId + "\n" + e.getMessage()
          + "\n\nCheck the server URL and token on the Connections screen.");
    }
  }

  private volatile boolean following;

  /**
   * A reply is running that this screen didn't start (app reopened, chat switched, connection
   * back): show Stop and draw the rest of it live, then reload the finished transcript.
   */
  private void followRunning(String session) {
    following = true;
    busyElsewhere = true;
    runOnUiThread(() -> sendMode(true));
    showThinking();
    io.execute(() -> {
      try {
        resume(session, new StringBuilder());
      } finally {
        following = false;
        busyElsewhere = false;
        runOnUiThread(this::hideThinking);
        runOnUiThread(() -> sendMode(streams > 0));
        if (session.equals(sessionId)) {
          loadHistory();
          sendNextQueued();
        }
      }
    });
  }

  private String renderedSession = "";

  /** Redraw a chat. Reloading the same chat keeps your place if you had scrolled up; else go to the end. */
  private void renderHistory(JSONArray arr) {
      runOnUiThread(() -> {
        boolean same = sessionId.equals(renderedSession);
        boolean keep = same && !atBottom();
        int y = transcriptScroll.getScrollY();
        renderedSession = sessionId;
        transcriptScroll.post(() -> {  // after the new views are laid out
          if (keep) transcriptScroll.scrollTo(0, y);
          else transcriptScroll.fullScroll(View.FOCUS_DOWN);
        });
        clearTranscript();
        for (int i = 0; i < arr.length(); i++) {
          JSONObject m = arr.optJSONObject(i);
          if (m == null) continue;
          String role = m.optString("role");
          JSONArray parts = m.optJSONArray("parts");
          for (int j = 0; parts != null && j < parts.length(); j++) {
            JSONObject part = parts.optJSONObject(j);
            String type = part.optString("type");
            if ("text".equals(type)) {
              String t = part.optString("text");
              if ("user".equals(role)) userBubble(t);
              else append(t + "\n", FG);
            } else if ("tool_call".equals(type)) {
              toolCard(part.optString("name"), part.optString("input"));
            }
          }
        }
      });
  }

  private void newSession() {
    if (nativeMode) {
      try {
        if (!ensureEngine()) return;
        JSONObject r = new JSONObject(NativeEngine.create());
        if (r.has("error")) { show(r.optString("error")); return; }
        String id = r.optString("id");
        sessionId = id;
        loadSessionSettings();
        getSharedPreferences("shaman", MODE_PRIVATE).edit().putString(sessionPref(), id).apply();
        runOnUiThread(() -> {
          setChatTitle("New chat");
          selectTab(0);
          clearTranscript();
        });
      } catch (Exception e) {
        show("error: " + e);
      } finally {
        runOnUiThread(() -> newButton.setEnabled(true));
      }
      return;
    }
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
      loadSessionSettings();
      getSharedPreferences("shaman", MODE_PRIVATE).edit().putString(sessionPref(), id).apply();
      runOnUiThread(() -> {
        setChatTitle("New chat");
        selectTab(0);
        clearTranscript();  // a new session starts with an empty window, not the old transcript
        append("new session " + id + "\n", CYAN);
      });
      status("created " + id);
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
      status(e.getClass().getSimpleName() + ": " + e.getMessage() + "  ("
          + (reqUrl.isEmpty() ? base() : reqUrl) + ")");
    } finally {
      runOnUiThread(() -> newButton.setEnabled(true));
    }
  }

  /**
   * Render one SSE stream until the turn ends. Returns true on done/error, false if the stream
   * ended first (connection lost). With session set, other sessions' events (/event) are skipped.
   */
  private boolean pump(BufferedReader r, StringBuilder reply, String session) throws Exception {
    String event = "", mine = sessionId;
    for (String line; (line = r.readLine()) != null; ) {
      if (!mine.equals(sessionId)) return true;  // user switched/started a session: stop drawing this one
      if (line.startsWith("event: ")) { event = line.substring(7).trim(); continue; }
      if (!line.startsWith("data: ")) continue;
      JSONObject d = new JSONObject(line.substring(6));
      if (session != null && !session.equals(d.optString("session"))) continue;
      if (onEvent(event, d, reply)) return true;
    }
    return false;
  }

  /**
   * Render one event of a turn (server SSE or native engine; same names and fields). Returns true
   * when the turn is over (done or error).
   */
  private boolean onEvent(String event, JSONObject d, StringBuilder reply) {
    if ("text".equals(event)) {
      reply.append(d.optString("text"));
      append(d.optString("text"), FG);
      assistantEchoText.append(d.optString("text"));
      String tail = assistantEchoText.toString();
      if (tail.length() > 400) tail = "…" + tail.substring(tail.length() - 400);
      liveEcho(assistantEcho, tail, FG);
    }
    else if ("tool_start".equals(event)) {
      String name = d.optString("name"), input = d.optString("input");
      runOnUiThread(() -> toolCard(name, input));
    }
    else if ("permission".equals(event)) {
      askPermission(d.optString("id"), d.optString("title"));
    }
    else if ("question".equals(event)) {
      append("\n[question] " + d.optString("question") + "\n", AMBER);
      askQuestion(d);
    }
    else if ("error".equals(event)) append("\n[error] " + d.optString("message") + "\n", RED);
    else if ("done".equals(event)) {
      append(money(d.optDouble("cost", 0)) + " · " + tokens(d.optLong("input_tokens", 0)) + " in / "
          + tokens(d.optLong("output_tokens", 0)) + " out\n", MUTED);
      String spoken = reply.toString().trim();
      boolean speak = sessVoice.isEmpty() ? speakReplies : "On".equals(sessVoice);
      echo(assistantEcho, assistantEchoText.toString(), FG, 4000);
      if (!speak || spoken.isEmpty()) setVoiceState(0);
      if (speak && !spoken.isEmpty()) {
        String speaker = sessPersonalityName.isEmpty() ? assistantName : sessPersonalityName;
        double pitch = sessPitch > 0 ? sessPitch : personaPitch;
        double rate = sessRate > 0 ? sessRate : personaRate;
        runOnUiThread(() -> {
          jarvisStatus.setText(speaker + ": " + spoken);
          if (tts != null) {
            tts.setPitch((float) pitch);
            tts.setSpeechRate((float) rate);
            speakReply(spoken);
          } else {
            setVoiceState(0);
          }
        });
      }
      return true;
    }
    return "error".equals(event);
  }

  /**
   * The stream dropped (Wi-Fi change, screen off) but the server keeps working: follow the turn on
   * /event until it ends, or reload the transcript if it already has. Retries for about 5 minutes.
   */
  private boolean resume(String session, StringBuilder reply) {
    for (int attempt = 0; attempt < 60; attempt++) {
      try {
        if (attempt > 0) Thread.sleep(5000);
        HttpURLConnection ev = open("/event", "GET");
        ev.setReadTimeout(60000);  // the server pings /event every 15 s
        BufferedReader r = new BufferedReader(new InputStreamReader(ev.getInputStream()));
        // Subscribe first, then ask: a turn that ends in between is caught either way.
        HttpURLConnection st = open("/session/" + session, "GET");
        if (st.getResponseCode() == 200 && !new JSONObject(readAll(st.getInputStream())).optBoolean("busy", true)) {
          ev.disconnect();
          DebugLog.i("net", "resume: turn already finished; reloading");
          loadHistory();
          if (voiceState == 2) setVoiceState(0);
          return true;
        }
        append("\n[reconnected]\n", MUTED);
        DebugLog.i("net", "resume: following /event (attempt " + attempt + ")");
        if (pump(r, reply, session)) return true;
      } catch (Exception e) {
        DebugLog.e("net", "resume attempt " + attempt, e);
      }
    }
    return false;
  }

  private void sendMessage(String text) {
    if (text.isEmpty()) { setVoiceState(0); return; }
    boolean counted = false;
    String style = sessPersonalityPrompt.isEmpty() ? personalityPrompt : sessPersonalityPrompt;
    String styled = style.isEmpty() ? text : "Style guidance for your reply: " + style + "\n\n" + text;
    setVoiceState(2);
    try {
      if (sessionId.isEmpty()) {
        newSession();
        if (sessionId.isEmpty()) return;
      }
      if (nativeMode) {  // run the turn right here; same events, same rendering
        counted = true;
        streams++;
        runOnUiThread(() -> {
          sendButton.setEnabled(true);
          sendMode(true);
        });
        final TextView promotedN = promoteBubble;
        promoteBubble = null;
        final String shownN = text;
        if (promotedN == null) runOnUiThread(() -> userBubble(shownN));
        showThinking();
        final StringBuilder replyN = new StringBuilder();
        assistantEchoText.setLength(0);
        String effort = sessEffort.isEmpty() || "default".equals(sessEffort) ? "" : sessEffort;
        NativeEngine.prompt(sessionId, styled, sessModel, effort, new String[0], nativeCallback(replyN));
        return;
      }
      HttpURLConnection c = open("/session/" + sessionId + "/message", "POST");
      JSONObject req = new JSONObject().put("text", styled);
      if (!sessModel.isEmpty()) req.put("model", sessModel);
      if (!sessEffort.isEmpty() && !"default".equals(sessEffort)) req.put("effort", sessEffort);
      if (!sessAgent.isEmpty()) req.put("agent", sessAgent);
      try (OutputStream out = c.getOutputStream()) {
        out.write(req.toString().getBytes());
      }
      int code = c.getResponseCode();
      if (code == 409) {
        busyElsewhere = true;
        runOnUiThread(() -> sendMode(true));
        show("This session is still working on the previous reply.\nTap Stop to abort it, or wait for it to finish.\n");
        return;
      }
      if (code == 404) {
        forgetSession("that session no longer exists on the server");
        return;
      }
      if (code == 401) { show("The server rejected the token. Update it on the Connect tab.\n"); return; }
      if (code >= 400) { show("HTTP " + code + ": " + readAll(c.getErrorStream())); return; }
      counted = true;
      streams++;
      setConn(1);
      showThinking();
      runOnUiThread(() -> {  // accepted: the button becomes Stop for this reply
        sendButton.setEnabled(true);
        sendMode(true);
      });
      final String shown = text;
      final TextView promoted = promoteBubble;
      promoteBubble = null;
      if (promoted == null) runOnUiThread(() -> userBubble(shown));
      BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()));
      StringBuilder reply = new StringBuilder();
      assistantEchoText.setLength(0);
      boolean finished;
      try {
        finished = pump(r, reply, null);
      } catch (java.io.IOException e) {
        DebugLog.e("net", "stream dropped", e);
        finished = false;
      }
      if (!finished) {
        append("\n[connection lost · reconnecting…]\n", AMBER);
        if (!resume(sessionId, reply)) show("Lost the connection to shaman. The reply will be in the session when it's back.");
      }
    } catch (Exception e) {
      log("error: " + e);
      show("error: " + e);
    } finally {
      if (counted) streams--;
      runOnUiThread(this::hideThinking);
      runOnUiThread(() -> {
        sendButton.setEnabled(true);  // busy() disabled it on tap; it must always come back
        sendMode(streams > 0 || busyElsewhere);
      });
      sendNextQueued();
      if (voiceState == 2) setVoiceState(0);
    }
  }

  // ---- transcript output ------------------------------------------------------

  /**
   * Add text to the transcript. Reply text (FG) streams into one readable markdown block; any other
   * color is a small note (tool calls, status). Consecutive appends of one color extend the same view.
   */
  private void append(String text, int color) {
    runOnUiThread(() -> {
      if (lastView == null || lastColor != color) {
        if (text.trim().isEmpty()) return;  // a bare newline between blocks: spacing does that job
        dropEmptyState();
        hideThinking();
        TextView t = new TextView(this);
        if (color == FG) {
          t.setOnLongClickListener(v -> {
            messageMenu(v, t.getText().toString(), false);
            return true;
          });
          t.setTextColor(FG);
          t.setTextSize(15.5f);
          t.setLineSpacing(0, 1.25f);
        } else {
          t.setTextColor(color);
          t.setTextSize(12.5f);
          t.setTypeface(Typeface.MONOSPACE);
        }
        LinearLayout.LayoutParams lp = matchWrap(0);
        lp.topMargin = dp(color == FG ? 10 : 6);
        transcript.addView(t, lp);
        lastView = t;
        lastColor = color;
        lastRaw.setLength(0);
      }
      lastRaw.append(text);
      String raw = lastRaw.toString().replaceAll("^\\s+|\\s+$", "");
      lastView.setText(color == FG ? Md.render(raw, CODE_BG) : raw);
      scrollToEnd();
    });
  }

  /** Your message, right-aligned in a bubble. The style-guidance prefix the app adds is hidden. */
  private void userBubble(String text) {
    String t = text;
    if (t.startsWith("Style guidance for your reply: ")) {
      int cut = t.indexOf("\n\n");
      if (cut > 0) t = t.substring(cut + 2);
    }
    dropEmptyState();
    hideThinking();
    TextView b = makeBubble(t);
    lastUserBubble = b;
    transcript.addView(b, bubbleParams());
    lastView = null;
    scrollToEnd();
  }

  private LinearLayout.LayoutParams bubbleParams() {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    lp.gravity = Gravity.END;
    lp.topMargin = dp(16);
    return lp;
  }

  private TextView makeBubble(String t) {
    TextView b = new TextView(this);
    b.setText(t.trim());
    b.setTextColor(FG);
    b.setTextSize(15.5f);
    b.setLineSpacing(0, 1.2f);
    String plain = t.trim();
    b.setOnLongClickListener(v -> {
      messageMenu(v, plain, true);
      return true;
    });
    b.setPadding(dp(14), dp(10), dp(14), dp(10));
    b.setBackground(box(PANEL2, 0, 18));
    b.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.78));
    return b;
  }

  /**
   * Touch feedback for custom-drawn buttons: a ripple over the shape plus a gentle press-in, eased
   * so it reads as a press rather than a flicker (a plain drawable background shows no state at all).
   */
  private void pressable(View v, GradientDrawable shape) {
    v.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x33FFFFFF), shape, null));
    v.setStateListAnimator(null);  // flat: no elevation jump
    v.setOnTouchListener((view, e) -> {
      switch (e.getActionMasked()) {
        case android.view.MotionEvent.ACTION_DOWN:
          view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
          view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(140)
              .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
          break;
        case android.view.MotionEvent.ACTION_UP:
        case android.view.MotionEvent.ACTION_CANCEL:
          view.animate().scaleX(1f).scaleY(1f).setDuration(220)
              .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
          break;
        default:
          break;
      }
      return false;  // still a normal click/long-press
    });
  }

  private void clearTranscript() {
    transcript.removeAllViews();
    lastView = null;
    transcript.addView(emptyState());
  }

  /** New chat: the shaman mark, a question and a few starters that send on tap. */
  private View emptyState() {
    LinearLayout e = new LinearLayout(this);
    e.setTag("empty");
    e.setOrientation(LinearLayout.VERTICAL);
    e.setGravity(Gravity.CENTER_HORIZONTAL);
    e.setPadding(0, dp(120), 0, dp(20));
    TextView mark = new TextView(this);
    mark.setText("\u25C6");
    mark.setTextSize(28);
    mark.setTextColor(CYAN);
    mark.setGravity(Gravity.CENTER);
    mark.setBackground(box(0, CYAN, 999));
    e.addView(mark, new LinearLayout.LayoutParams(dp(68), dp(68)));
    TextView q = new TextView(this);
    q.setText("What are we building?");
    q.setTextColor(FG);
    q.setTextSize(22);
    q.setTypeface(Typeface.DEFAULT_BOLD);
    q.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams qlp = matchWrap(dp(20));
    qlp.topMargin = dp(22);
    e.addView(q, qlp);
    for (String starter : new String[] {"Review my last commit", "Find and fix failing tests", "Explain this repo"}) {
      TextView t = new TextView(this);
      t.setText(starter);
      t.setTextColor(FG);
      t.setTextSize(14);
      t.setPadding(dp(18), dp(10), dp(18), dp(10));
      pressable(t, box(PANEL2, 0, 999));
      t.setOnClickListener(v -> {
        promptField.setText(starter);
        sendButton.performClick();
      });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
      lp.bottomMargin = dp(10);
      e.addView(t, lp);
    }
    return e;
  }

  /** Drop the empty state once there is something to show. */
  private void dropEmptyState() {
    if (transcript.getChildCount() > 0 && "empty".equals(transcript.getChildAt(0).getTag())) transcript.removeViewAt(0);
  }

  /** A tool call as a slim card: the tool in accent, its main argument muted. */
  private void toolCard(String name, String input) {
    dropEmptyState();
    hideThinking();
    String detail = input;
    try {  // show the argument that says what happened, not the whole JSON
      JSONObject in = new JSONObject(input);
      for (String k : new String[] {"filePath", "path", "command", "pattern", "url", "query", "description"})
        if (in.has(k)) { detail = in.optString(k); break; }
    } catch (Exception ignored) {}
    if (detail.length() > 80) detail = detail.substring(0, 79) + "\u2026";
    SpannableStringBuilder sb = new SpannableStringBuilder("\u203A " + name);
    sb.setSpan(new ForegroundColorSpan(CYAN), 0, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    int at = sb.length();
    sb.append("  ").append(detail);
    sb.setSpan(new ForegroundColorSpan(MUTED), at, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    TextView t = new TextView(this);
    t.setText(sb);
    t.setTypeface(Typeface.MONOSPACE);
    t.setTextSize(12.5f);
    t.setSingleLine(true);
    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
    t.setPadding(dp(12), dp(8), dp(12), dp(8));
    t.setBackground(box(PANEL, LINE, 10));
    LinearLayout.LayoutParams lp = matchWrap(0);
    lp.topMargin = dp(8);
    transcript.addView(t, lp);
    lastView = null;
    scrollToEnd();
    if (streams > 0) showThinking();  // the tool runs, then the model thinks again
  }

  private TextView chip(String text, View.OnClickListener click) {
    TextView c = new TextView(this);
    c.setText(text);
    c.setTextColor(MUTED);
    c.setTextSize(12);
    c.setSingleLine(true);
    c.setPadding(dp(12), dp(6), dp(12), dp(6));
    pressable(c, box(0, LINE, 999));
    c.setOnClickListener(click);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    lp.rightMargin = dp(8);
    c.setLayoutParams(lp);
    return c;
  }

  private TextView sectionHeader(String text) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(MUTED);
    t.setTextSize(11.5f);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setLetterSpacing(0.08f);
    t.setPadding(dp(6), 0, 0, 0);
    return t;
  }

  private void setChatTitle(String t) {
    chatTitle = t == null || t.isEmpty() ? "Chat" : t;
    runOnUiThread(() -> {
      if (panels != null && panels[0].getVisibility() == View.VISIBLE) sectionTitle.setText(chatTitle);
    });
  }

  /** Session titles come from the first message, which may carry the app's style prefix. */
  private static String cleanTitle(String title) {
    if (title == null || title.isEmpty() || title.startsWith("Style guidance")) return "Chat";
    return title;
  }

  /** Where chats run and whether it answers: "● Server · host". */
  private void setConn(int state) {
    connState = state;
    runOnUiThread(() -> {
      String host = nativeMode ? "beta" : (reqUrl.isEmpty() ? base() : reqUrl).replaceFirst("^https?://", "");
      String word = nativeMode ? (state == 2 ? "This phone \u00B7 not set up" : "This phone")
          : state == 1 ? "Server" : state == 2 ? "Server unreachable" : "Server";
      int dot = nativeMode ? (state == 2 ? AMBER : CYAN) : state == 1 ? GREEN : state == 2 ? RED : MUTED;
      for (TextView t : new TextView[] {connView, drawerConn}) {
        if (t == null) continue;
        SpannableStringBuilder sb = new SpannableStringBuilder("\u25CF ");
        sb.setSpan(new ForegroundColorSpan(dot), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(word).append(" \u00B7 ").append(host);
        t.setText(sb);
        t.setTextColor(MUTED);
      }
    });
  }

  private static String tokens(long n) {
    return n >= 1000 ? String.format(java.util.Locale.US, "%.1fk", n / 1000.0) : String.valueOf(n);
  }

  private void newChat() {
    capture();
    closeDrawerIfOpen();
    selectTab(0);
    busy(newButton, true);
    io.execute(this::newSession);
  }

  private void closeDrawerIfOpen() {
    if (drawer != null && drawer.getVisibility() == View.VISIBLE) closeDrawer();
  }

  /** Follow new output only if the reader is already at the bottom; otherwise leave them be. */
  private void scrollToEnd() {
    if (!atBottom()) {
      jumpButton.setVisibility(View.VISIBLE);
      return;
    }
    transcriptScroll.post(() -> transcriptScroll.fullScroll(View.FOCUS_DOWN));
  }

  private boolean atBottom() {
    View body = transcriptScroll.getChildAt(0);
    return body == null || body.getBottom() - (transcriptScroll.getHeight() + transcriptScroll.getScrollY()) < dp(120);
  }

  // ---- thinking indicator -----------------------------------------------------

  /** A spinner and "Thinking…" at the bottom of the chat while a turn runs and nothing is streaming. */
  private void showThinking() {
    runOnUiThread(() -> {
      if (thinkingView != null) return;
      LinearLayout row = new LinearLayout(this);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setContentDescription("Thinking");
      android.widget.ProgressBar spin = new android.widget.ProgressBar(this);
      spin.setIndeterminate(true);
      spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(CYAN));
      row.addView(spin, new LinearLayout.LayoutParams(dp(20), dp(20)));
      TextView t = new TextView(this);
      t.setText("Thinking\u2026");
      t.setTextColor(MUTED);
      t.setTextSize(13.5f);
      t.setPadding(dp(10), 0, 0, 0);
      row.addView(t);
      LinearLayout.LayoutParams lp = matchWrap(0);
      lp.topMargin = dp(14);
      transcript.addView(row, lp);
      thinkingView = row;
      lastView = null;
      scrollToEnd();
    });
  }

  /** Called on the UI thread before anything is drawn into the transcript. */
  private void hideThinking() {
    if (thinkingView == null) return;
    transcript.removeView(thinkingView);
    thinkingView = null;
  }

  // ---- message actions ----------------------------------------------------------

  private void copy(String text) {
    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("shaman", text));
    status("copied");
  }

  /** Long-press menu for a reply or a prompt; the newest prompt can also be edited or retried. */
  private void messageMenu(View v, String text, boolean mine) {
    v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
    boolean last = mine && v == lastUserBubble;
    java.util.List<String> items = new java.util.ArrayList<>(java.util.Arrays.asList("Copy", "Select text"));
    if (last) { items.add("Edit and resend"); items.add("Retry"); }
    new android.app.AlertDialog.Builder(this)
        .setItems(items.toArray(new String[0]), (d, w) -> {
          String pick = items.get(w);
          if (pick.equals("Copy")) copy(text);
          else if (pick.equals("Select text")) {
            TextView sel = new TextView(this);
            sel.setText(text);
            sel.setTextIsSelectable(true);
            sel.setTextColor(FG);
            sel.setPadding(dp(20), dp(16), dp(20), dp(8));
            ScrollView sv = new ScrollView(this);
            sv.addView(sel);
            new android.app.AlertDialog.Builder(this).setView(sv).setPositiveButton("Done", null).show();
          } else rewind(pick.startsWith("Edit"));
        }).show();
  }

  /** Undo the newest prompt on the server (files too), then put it back to edit, or send it again. */
  private void rewind(boolean edit) {
    if (streams > 0 || busyElsewhere) { status("wait for the reply to finish, or tap Stop"); return; }
    if (nativeMode) { status("edit and retry come to phone chats soon"); return; }
    capture();
    io.execute(() -> {
      try {
        HttpURLConnection t = open("/session/" + sessionId + "/turns", "GET");
        JSONArray turns = new JSONArray(readAll(t.getInputStream()));
        if (turns.length() == 0) { status("nothing to undo"); return; }
        int turn = turns.getJSONObject(turns.length() - 1).optInt("turn");
        HttpURLConnection c = open("/session/" + sessionId + "/revert", "POST");
        try (OutputStream out = c.getOutputStream()) {
          out.write(new JSONObject().put("turn", turn).toString().getBytes());
        }
        int code = c.getResponseCode();
        String body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
        if (code >= 400) { status("could not undo: " + body); return; }
        String text = new JSONObject(body).optString("text");
        if (text.startsWith("Style guidance for your reply: ") && text.contains("\n\n"))
          text = text.substring(text.indexOf("\n\n") + 2);
        loadHistory();
        final String prompt = text;
        if (edit) runOnUiThread(() -> {
          promptField.setText(prompt);
          promptField.setSelection(prompt.length());
          promptField.requestFocus();
        });
        else sendMessage(prompt);
      } catch (Exception e) {
        status("undo error: " + e.getMessage());
      }
    });
  }

  /** Send stays available (it queues while busy); Stop shows beside it while a reply runs. */
  private void sendMode(boolean busy) {
    sendButton.setText("\u2191");
    sendButton.setTextColor(DARK);
    pressable(sendButton, box(CYAN, 0, 999));
    sendButton.setContentDescription(busy ? "Queue message" : "Send");
    if (stopButton != null) stopButton.setVisibility(busy ? View.VISIBLE : View.GONE);
    if (micButton != null) micButton.setVisibility(View.VISIBLE);  // always there, like Claude
  }

  /** The composer's + : chat options. Attachments join here with image support. */
  private void plusMenu() {
    capture();
    String[] items = {"Model", "Effort", "Agent", "Chat settings", "New chat"};
    new android.app.AlertDialog.Builder(this)
        .setItems(items, (d, which) -> {
          switch (which) {
            case 0: chooseModel(); break;
            case 1: chooseEffort(); break;
            case 2: chooseAgent(); break;
            case 3: sessionSettingsDialog(); break;
            default: newChat();
          }
        })
        .show();
  }

  private void enqueue(String text) {
    TextView b = makeBubble(text);
    b.setAlpha(0.55f);
    Object[] item = {text, b};
    b.setOnClickListener(v -> {  // tap a queued message to take it back
      queued.remove(item);
      queueBox.removeView(b);
      promptField.setText(text);
    });
    queued.add(item);
    LinearLayout.LayoutParams lp = bubbleParams();
    queueBox.addView(b, lp);
    status("queued \u00B7 sends when this reply ends (tap it to edit)");
    scrollToEnd();
  }

  /** After a reply ends: send the next queued message, if any. */
  private void sendNextQueued() {
    runOnUiThread(() -> {
      if (streams > 0 || busyElsewhere || queued.isEmpty()) return;
      Object[] item = queued.poll();
      TextView b = (TextView) item[1];
      queueBox.removeView(b);
      b.setOnClickListener(null);
      b.setAlpha(1f);
      dropEmptyState();
      lastUserBubble = b;
      b.setOnClickListener(null);
      transcript.addView(b, bubbleParams());
      lastView = null;
      promoteBubble = b;
      String text = (String) item[0];
      io.execute(() -> sendMessage(text));
    });
  }

  private void show(String s) {
    runOnUiThread(() -> {
      clearTranscript();
      append(s + "\n", MUTED);
    });
  }
}
