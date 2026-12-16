package dev.shaman.mobile;

/** Bridge to the native shaman C++ core (libshaman_jni.so). */
public final class NativeCore {
  static {
    System.loadLibrary("shaman_jni");
  }

  public static native String version();

  public static native int builtinProviders();

  public static native int builtinModels();

  /** JSON array of builtin providers and their models. */
  public static native String catalog();

  private NativeCore() {}
}
