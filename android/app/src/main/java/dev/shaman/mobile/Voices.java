package dev.shaman.mobile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Friendly names for the TTS engine's voices. Android reports no gender, so Google's voice codes
 * (e.g. "en-us-x-iom-local") are mapped from a small known table; anything else is "Voice N".
 * Pure Java so it can be checked off-device.
 */
final class Voices {
  private Voices() {}

  /** One pickable voice: the engine's name plus what the user sees. */
  static final class Choice {
    final String name, label;
    final boolean online;
    Choice(String name, String label, boolean online) {
      this.name = name;
      this.label = label;
      this.online = online;
    }
  }

  // Google TTS voice codes whose gender is known (the part after "-x-").
  private static final Map<String, Character> GENDER = new HashMap<>();
  static {
    for (String f : new String[] {"tpf", "sfg", "iob", "iog", "tpc", "gba", "gbc", "gbg", "aua", "auc"}) GENDER.put(f, 'F');
    for (String m : new String[] {"iol", "iom", "tpd", "gbb", "gbd", "rjs", "aud"}) GENDER.put(m, 'M');
  }

  /** "en-us-x-iom-local" -> 'M', unknown -> '?'. */
  static char gender(String name) {
    int x = name.indexOf("-x-");
    if (x < 0) return '?';
    String code = name.substring(x + 3).split("[-#]")[0].toLowerCase(Locale.ROOT);
    Character g = GENDER.get(code);
    return g == null ? '?' : g;
  }

  /**
   * Label voices for `language` (e.g. "en"): females, then males, then the rest, each numbered;
   * the region is added when voices from several regions are listed. Each entry of `voices` is
   * {name, localeTag like "en-US", "online" or "local"}.
   */
  static List<Choice> label(List<String[]> voices, String language) {
    List<String[]> mine = new ArrayList<>();
    java.util.Set<String> regions = new java.util.HashSet<>();
    for (String[] v : voices) {
      if (!v[1].toLowerCase(Locale.ROOT).startsWith(language.toLowerCase(Locale.ROOT))) continue;
      mine.add(v);
      regions.add(region(v[1]));
    }
    Collections.sort(mine, (a, b) -> {
      int ga = rank(gender(a[0])), gb = rank(gender(b[0]));
      if (ga != gb) return ga - gb;
      int r = region(a[1]).compareTo(region(b[1]));
      return r != 0 ? r : a[0].compareTo(b[0]);
    });
    List<Choice> out = new ArrayList<>();
    int f = 0, m = 0, o = 0;
    for (String[] v : mine) {
      char g = gender(v[0]);
      String base = g == 'F' ? "Female " + (++f) : g == 'M' ? "Male " + (++m) : "Voice " + (++o);
      String where = regions.size() > 1 && !region(v[1]).isEmpty() ? " · " + region(v[1]) : "";
      boolean online = "online".equals(v[2]);
      out.add(new Choice(v[0], base + where + (online ? " (online)" : ""), online));
    }
    return out;
  }

  private static int rank(char g) { return g == 'F' ? 0 : g == 'M' ? 1 : 2; }

  private static String region(String tag) {
    int i = tag.indexOf('-');
    return i < 0 ? "" : tag.substring(i + 1).toUpperCase(Locale.ROOT);
  }

  /** Pitch presets offered beside the voice; also make a single-voice engine sound deeper or brighter. */
  static final String[] PITCH_NAMES = {"Deeper", "Normal", "Brighter"};
  static final float[] PITCHES = {0.8f, 1.0f, 1.2f};
}
