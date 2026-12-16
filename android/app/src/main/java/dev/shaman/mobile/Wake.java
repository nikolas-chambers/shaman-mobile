package dev.shaman.mobile;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Wake-phrase matching shared by the app and the floating bubble. */
final class Wake {
  private Wake() {}

  /**
   * The phrase as whole words, case-insensitive, with any punctuation or spacing between its words:
   * "spark" matches "Spark, are you…" but not "sparkle"; "hey spark" matches "hey, Spark".
   */
  static Pattern pattern(String phrase) {
    String[] words = phrase.trim().toLowerCase().split("[\\s\\p{Punct}]+");
    StringBuilder re = new StringBuilder("(?<![\\p{L}\\p{N}])");
    for (int i = 0; i < words.length; i++) {
      if (i > 0) re.append("[\\s\\p{Punct}]+");
      re.append(Pattern.quote(words[i]));
    }
    re.append("(?![\\p{L}\\p{N}])");
    return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  }

  /** What was said after the phrase in the first hypothesis that contains it ("" if nothing), or null if none does. */
  static String after(List<String> hypotheses, String phrase) {
    if (phrase.trim().isEmpty()) return null;
    Pattern p = pattern(phrase);
    for (String h : hypotheses) {
      if (h == null) continue;
      Matcher m = p.matcher(h);
      if (m.find()) return h.substring(m.end()).replaceFirst("^[\\s\\p{Punct}]+", "").trim();
    }
    return null;
  }
}
