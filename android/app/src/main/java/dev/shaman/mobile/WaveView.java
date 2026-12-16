package dev.shaman.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Rolling amplitude bars: mic RMS while listening, synthetic waves while speaking. */
public class WaveView extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float[] levels = new float[32];
  private int color = 0xFF22E4F0;

  public WaveView(Context c) {
    super(c);
    java.util.Arrays.fill(levels, 0.05f);
  }

  public void setColor(int c) {
    color = c;
    invalidate();
  }

  /** Push one amplitude sample (0..1); older samples scroll left. */
  public void push(float level) {
    System.arraycopy(levels, 1, levels, 0, levels.length - 1);
    levels[levels.length - 1] = Math.max(0.05f, Math.min(1f, level));
    invalidate();
  }

  public void reset() {
    java.util.Arrays.fill(levels, 0.05f);
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float w = getWidth(), h = getHeight();
    float gap = w / levels.length;
    float barW = Math.max(gap * 0.45f, 2f);
    paint.setColor(color);
    for (int i = 0; i < levels.length; i++) {
      float bh = Math.max(barW, levels[i] * h * 0.65f);
      float x = gap * i + gap / 2;
      canvas.drawRoundRect(x - barW / 2, (h - bh) / 2, x + barW / 2, (h + bh) / 2, barW / 2, barW / 2, paint);
    }
  }
}
