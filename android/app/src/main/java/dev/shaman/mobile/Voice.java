package dev.shaman.mobile;

import java.util.ArrayList;
import java.util.List;

/** Turns a markdown reply into speech-sized plain text. */
final class Voice {
  private Voice() {}

  /** Drop what reads badly aloud: code blocks, inline code marks, markdown symbols, bare URLs. */
  static String speakable(String md) {
    String s = md.replaceAll("(?s)```.*?(```|$)", " (code omitted) ");
    s = s.replaceAll("!?\\[([^\\]]*)\\]\\([^)]*\\)", "$1");   // [text](url) and images -> text
    s = s.replaceAll("https?://\\S+", "a link");
    s = s.replaceAll("`([^`]*)`", "$1");
    s = s.replaceAll("(?m)^\\s{0,3}(#{1,6}|>|[-*+]|\\d+\\.)\\s+", "");  // headings, quotes, list marks
    s = s.replaceAll("(?m)^\\s*\\|?\\s*:?-{3,}.*$", "");          // table rules
    s = s.replaceAll("[*_~|]+", " ");
    return s.replaceAll("[ \\t]+", " ").replaceAll("\\s*\\n\\s*\\n+", "\n").trim();
  }

  /** Pieces of at most max chars, split at sentence ends, then spaces (TextToSpeech rejects long input). */
  static List<String> chunks(String text, int max) {
    List<String> out = new ArrayList<>();
    String rest = text.trim();
    while (rest.length() > max) {
      int cut = -1;
      for (String end : new String[] {". ", "! ", "? ", "\n"}) cut = Math.max(cut, rest.lastIndexOf(end, max - 1));
      if (cut < max / 3) cut = rest.lastIndexOf(' ', max - 1);
      if (cut <= 0) cut = max - 1;
      out.add(rest.substring(0, cut + 1).trim());
      rest = rest.substring(cut + 1).trim();
    }
    if (!rest.isEmpty()) out.add(rest);
    return out;
  }
}
