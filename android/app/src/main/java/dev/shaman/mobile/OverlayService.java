package dev.shaman.mobile;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Floating assistant bubble: an animated circle over other apps that listens for the
 * wake phrase and opens the assistant with what you said. Needs the "display over
 * other apps" permission; runs as a microphone foreground service.
 */
public class OverlayService extends Service {
  private WindowManager wm;
  private View bubbleView;
  private SpeechRecognizer speech;
  private ValueAnimator pulse;
  private android.media.AudioManager audio;
  private boolean muted;
  private String wakePhrase = "hey assistant";
  private boolean active;
  private int idleErrors, readyLogged;

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    DebugLog.init(this);
    String action = intent == null ? null : intent.getAction();
    DebugLog.i("bubble", "command " + action);
    if ("stop".equals(action)) {
      stopSelf();
      return START_NOT_STICKY;
    }
    startForeground(7, notification());
    if (bubbleView == null) addBubble();
    if ("pause".equals(action)) pauseWake();  // the app is in front and owns the mic
    else startWake();
    return START_STICKY;
  }

  @Override
  public void onDestroy() {
    active = false;
    mute(false);
    if (pulse != null) pulse.cancel();
    if (speech != null) {
      speech.cancel();
      speech.destroy();
      speech = null;
    }
    if (bubbleView != null && wm != null) {
      try {
        wm.removeView(bubbleView);
      } catch (Exception ignored) {
      }
      bubbleView = null;
    }
    super.onDestroy();
  }

  private int dp(float n) {
    return (int) (n * getResources().getDisplayMetrics().density);
  }

  // ---- notification (required for a foreground service) ----

  private Notification notification() {
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26) {
      nm.createNotificationChannel(new NotificationChannel(
          "bubble", "Assistant bubble", NotificationManager.IMPORTANCE_LOW));
      return new Notification.Builder(this, "bubble")
          .setContentTitle("Assistant is listening")
          .setContentText("Tap the bubble to open · drag to move")
          .setSmallIcon(android.R.drawable.ic_btn_speak_now)
          .setOngoing(true)
          .build();
    }
    return new Notification.Builder(this)
        .setContentTitle("Assistant is listening")
        .setContentText("Tap the bubble to open · drag to move")
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setPriority(Notification.PRIORITY_LOW)
        .build();
  }

  // ---- the bubble ----

  private void addBubble() {
    wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    FrameLayout container = new FrameLayout(this);
    BubbleView circle = new BubbleView(this);
    container.addView(circle, new FrameLayout.LayoutParams(dp(64), dp(64)));

    int type = Build.VERSION.SDK_INT >= 26
        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        : WindowManager.LayoutParams.TYPE_PHONE;
    WindowManager.LayoutParams params = new WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
    params.gravity = Gravity.TOP | Gravity.START;
    params.x = dp(16);
    params.y = dp(220);

    container.setOnTouchListener(new View.OnTouchListener() {
      float downX, downY;
      int startX, startY;
      long downAt;

      @Override
      public boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
          case MotionEvent.ACTION_DOWN:
            downX = e.getRawX();
            downY = e.getRawY();
            startX = params.x;
            startY = params.y;
            downAt = System.currentTimeMillis();
            return true;
          case MotionEvent.ACTION_MOVE:
            params.x = startX + (int) (e.getRawX() - downX);
            params.y = startY + (int) (e.getRawY() - downY);
            wm.updateViewLayout(container, params);
            return true;
          case MotionEvent.ACTION_UP:
            if (System.currentTimeMillis() - downAt < 400) openApp("");
            else if (Math.abs(e.getRawX() - downX) < 20 && Math.abs(e.getRawY() - downY) < 20
                && System.currentTimeMillis() - downAt > 900) stopSelf();
            return true;
          default:
            return false;
        }
      }
    });

    pulse = ValueAnimator.ofFloat(1f, 1.25f);
    pulse.setRepeatCount(ValueAnimator.INFINITE);
    pulse.setRepeatMode(ValueAnimator.REVERSE);
    pulse.setDuration(600);
    pulse.addUpdateListener(a -> circle.setPulse((float) a.getAnimatedValue()));
    pulse.start();

    wm.addView(container, params);
    bubbleView = container;
  }

  private void openApp(String wakeText) {
    Intent open = new Intent(this, MainActivity.class);
    open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    if (!wakeText.isEmpty()) open.putExtra("wake_text", wakeText);
    startActivity(open);
  }

  // ---- wake word ----

  private void startWake() {
    SharedPreferences prefs = getSharedPreferences("shaman", MODE_PRIVATE);
    String name = prefs.getString("assistant_name", "Assistant");
    String custom = prefs.getString("wake_phrase", "");
    wakePhrase = custom.isEmpty() ? "hey " + name.toLowerCase() : custom;
    if (speech == null) speech = SpeechRecognizer.createSpeechRecognizer(this);
    speech.setRecognitionListener(new RecognitionListener() {
      // The start beep has played: unmute so music and notifications aren't silenced while armed.
      @Override public void onReadyForSpeech(android.os.Bundle params) {
        if (readyLogged++ < 3) DebugLog.i("bubble", "recognizer ready");
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> mute(false), 400);
      }
      @Override public void onBeginningOfSpeech() {}
      @Override public void onRmsChanged(float rmsdB) {}
      @Override public void onBufferReceived(byte[] buffer) {}
      @Override public void onEndOfSpeech() {}
      @Override public void onEvent(int eventType, android.os.Bundle params) {}

      @Override public void onError(int error) {
        if (!active) return;
        // NO_MATCH / SPEECH_TIMEOUT are the normal "heard nothing" cycle; log the rest.
        // NO_MATCH / SPEECH_TIMEOUT are the normal idle cycle: log a sample, everything else always.
        boolean idle = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        if (!idle || idleErrors++ % 20 == 0) DebugLog.i("bubble", "recognizer error " + error + (idle ? " (idle x" + idleErrors + ")" : ""));
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(OverlayService.this::listen, 2000);
      }

      // Partial results end at the wake word, before the command is spoken: wait for the final one.
      @Override public void onPartialResults(android.os.Bundle partial) {}

      @Override public void onResults(android.os.Bundle results) {
        java.util.ArrayList<String> h = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        DebugLog.i("bubble", "heard " + h);
        if (!check(results) && active) listen();
      }
    });
    audio = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
    active = true;
    listen();
  }

  private boolean check(android.os.Bundle bundle) {
    if (!active || speech == null) return false;  // a late callback after pause/destroy
    java.util.ArrayList<String> heard =
        bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
    if (heard == null || heard.isEmpty()) return false;
    String rest = Wake.after(heard, wakePhrase);
    if (rest == null) return false;
    DebugLog.i("bubble", "wake: \"" + heard.get(0) + "\" -> command \"" + rest + "\"");
    pauseWake();
    openApp(rest);  // the app takes over; it resumes us when it goes to the background
    return true;
  }

  private void pauseWake() {
    active = false;
    if (speech != null) speech.cancel();
    mute(false);
  }

  private static final int[] BEEP_STREAMS = {
      android.media.AudioManager.STREAM_MUSIC,
      android.media.AudioManager.STREAM_SYSTEM,
      android.media.AudioManager.STREAM_NOTIFICATION};

  private void mute(boolean on) {
    if (audio == null || on == muted) return;
    for (int stream : BEEP_STREAMS) {
      try {
        audio.adjustStreamVolume(stream,
            on ? android.media.AudioManager.ADJUST_MUTE : android.media.AudioManager.ADJUST_UNMUTE, 0);
      } catch (Exception ignored) {
        // some devices lock certain streams
      }
    }
    muted = on;
  }

  static class BubbleView extends android.view.View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float pulse = 1f;

    BubbleView(android.content.Context c) {
      super(c);
      fill.setColor(0xFF22E4F0);
      ring.setStyle(Paint.Style.STROKE);
      ring.setStrokeWidth(c.getResources().getDisplayMetrics().density * 2f);
      ring.setColor(0x5522E4F0);
    }

    void setPulse(float p) {
      pulse = p;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      float cx = getWidth() / 2f, cy = getHeight() / 2f;
      float r = Math.min(cx, cy) * 0.55f * pulse;
      canvas.drawCircle(cx, cy, Math.min(cx, cy) * 0.85f, ring);
      canvas.drawCircle(cx, cy, r, fill);
    }
  }

  private void listen() {
    if (!active || speech == null) return;
    Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    mute(true);  // only for the start beep; onReadyForSpeech unmutes
    speech.startListening(intent);
  }
}
