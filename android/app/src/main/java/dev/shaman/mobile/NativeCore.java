package dev.shaman.mobile;

/** Bridge to the native shaman C++ core (libshaman_jni.so). */
public final class NativeCore {
  private static String loadError = "";

  static {
    try {
      System.loadLibrary("shaman_jni");
    } catch (Throwable t) {
      loadError = t.toString();
    }
  }

  /** Empty when the native library loaded; the dlopen/UnsatisfiedLinkError text otherwise. */
  public static String loadError() {
    return loadError;
  }

  public static native String version();

  public static native int builtinProviders();

  public static native int builtinModels();

  /** JSON array of builtin providers and their models, with the bundled curated DB merged in. */
  public static native String catalog(String curatedJson);

  /** Model count with the curated DB merged in. */
  public static native int mergedModels(String curatedJson);

  private NativeCore() {}
}
