package dev.shaman.mobile;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

/**
 * Just enough markdown for chat replies: fenced code blocks, `inline code`, **bold**, # headings and
 * "- " bullets. Unclosed markers (mid-stream) render as plain text until they close.
 */
final class Md {
  private Md() {}

  static CharSequence render(String md, int codeBg) {
    SpannableStringBuilder out = new SpannableStringBuilder();
    String[] lines = md.split("\n", -1);
    boolean inCode = false;
    int codeStart = 0;
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i];
      boolean last = i == lines.length - 1;
      if (line.trim().startsWith("```")) {
        if (!inCode) {
          inCode = true;
          codeStart = out.length();
        } else {
          inCode = false;
          codeSpan(out, codeStart, out.length(), codeBg);
        }
        continue;
      }
      if (inCode) {
        out.append(line);
        if (!last) out.append('\n');
        continue;
      }
      int start = out.length();
      int level = 0;
      while (level < line.length() && level < 6 && line.charAt(level) == '#') level++;
      if (level > 0 && level < line.length() && line.charAt(level) == ' ') {
        inline(out, line.substring(level + 1), codeBg);
        out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new RelativeSizeSpan(level == 1 ? 1.25f : level == 2 ? 1.15f : 1.05f), start, out.length(),
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      } else {
        String t = line;
        String lead = t.replaceFirst("^(\\s*)[-*+] ", "$1• ");  // bullets
        inline(out, lead, codeBg);
      }
      if (!last) out.append('\n');
    }
    if (inCode) codeSpan(out, codeStart, out.length(), codeBg);  // still streaming
    return out;
  }

  private static void codeSpan(SpannableStringBuilder sb, int from, int to, int bg) {
    if (to <= from) return;
    sb.setSpan(new TypefaceSpan("monospace"), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    sb.setSpan(new BackgroundColorSpan(bg), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    sb.setSpan(new RelativeSizeSpan(0.9f), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  }

  /** `code` and **bold** within one line. */
  private static void inline(SpannableStringBuilder out, String s, int codeBg) {
    int i = 0;
    while (i < s.length()) {
      if (s.charAt(i) == '`') {
        int end = s.indexOf('`', i + 1);
        if (end > i) {
          int from = out.length();
          out.append(s, i + 1, end);
          codeSpan(out, from, out.length(), codeBg);
          i = end + 1;
          continue;
        }
      } else if (s.startsWith("**", i)) {
        int end = s.indexOf("**", i + 2);
        if (end > i + 2) {
          int from = out.length();
          out.append(s, i + 2, end);
          out.setSpan(new StyleSpan(Typeface.BOLD), from, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
          i = end + 2;
          continue;
        }
      }
      out.append(s.charAt(i++));
    }
  }
}
