package dev.shaman.mobile;

import android.animation.ObjectAnimator;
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
  private ObjectAnimator pulse;
  private String wakePhrase = "hey assistant";
  private boolean active;

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent != null && "stop".equals(intent.getAction())) {
      stopSelf();
      return START_NOT_STICKY;
    }
    startForeground(7, notification());
    if (bubbleView == null) addBubble();
    startWake();
    return START_STICKY;
  }

  @Override
  public void onDestroy() {
    active = false;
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
    TextView circle = new TextView(this);
    circle.setText("\u25C9");
    circle.setTextSize(22);
    circle.setGravity(Gravity.CENTER);
    circle.setTextColor(0xFF021014);
    GradientDrawable oval = new GradientDrawable();
    oval.setShape(GradientDrawable.OVAL);
    oval.setColor(0xFF22E4F0);
    oval.setStroke(dp(2), 0xFF05070A);
    circle.setBackground(oval);
    container.addView(circle, new FrameLayout.LayoutParams(dp(56), dp(56)));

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

    pulse = ObjectAnimator.ofFloat(circle, "scaleX", 1f, 1.3f);
    ObjectAnimator pulseY = ObjectAnimator.ofFloat(circle, "scaleY", 1f, 1.3f);
    pulse.setRepeatCount(ObjectAnimator.INFINITE);
    pulse.setRepeatMode(ObjectAnimator.REVERSE);
    pulse.setDuration(450);
    pulseY.setRepeatCount(ObjectAnimator.INFINITE);
    pulseY.setRepeatMode(ObjectAnimator.REVERSE);
    pulseY.setDuration(450);
    android.animation.AnimatorSet set = new android.animation.AnimatorSet();
    set.playTogether(pulse, pulseY);
    set.start();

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
      @Override public void onReadyForSpeech(android.os.Bundle params) {}
      @Override public void onBeginningOfSpeech() {}
      @Override public void onRmsChanged(float rmsdB) {}
      @Override public void onBufferReceived(byte[] buffer) {}
      @Override public void onEndOfSpeech() {}
      @Override public void onEvent(int eventType, android.os.Bundle params) {}

      @Override public void onError(int error) {
        if (!active) return;
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(OverlayService.this::listen, 700);
      }

      @Override public void onPartialResults(android.os.Bundle partial) {
        check(partial);
      }

      @Override public void onResults(android.os.Bundle results) {
        if (!check(results) && active) listen();
      }
    });
    active = true;
    listen();
  }

  private boolean check(android.os.Bundle bundle) {
    java.util.ArrayList<String> heard =
        bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
    if (heard == null || heard.isEmpty()) return false;
    String text = heard.get(0);
    int at = text.toLowerCase().indexOf(wakePhrase);
    if (at < 0) return false;
    String rest = text.substring(at + wakePhrase.length()).trim().replaceAll("^[,.]?\\s*", "");
    speech.cancel();
    active = false;
    openApp(rest);
    stopSelf();  // the activity takes over the conversation
    return true;
  }

  private void listen() {
    if (!active) return;
    Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
    speech.startListening(intent);
  }
}
