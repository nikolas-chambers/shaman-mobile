package dev.shaman.mobile;

/**
 * Native shaman: the agent running inside the app (shaman_engine.cpp), with the user's own provider
 * keys and a workspace in app storage. Events use the same names and JSON as `shaman serve`'s
 * stream, so the chat renders both the same way. All calls block: use a background thread.
 */
final class NativeEngine {
  static {
    System.loadLibrary("shaman_jni");
  }

  private NativeEngine() {}

  /** Receives a running turn's progress (called on the prompting thread or a tool thread). */
  interface Callback {
    void event(String type, String json);
    /** A permission request; return "once", "always" or "reject". Blocks the agent until answered. */
    String ask(String json);
    /** A question from the agent; return the answer, or "" to skip. */
    String question(String json);
  }

  /** Start (or restart, after keys change) the engine. env: "KEY=value" lines. Returns "" or an error. */
  static native String init(String home, String workspace, String env);
  /** [{id, title, updated, created}], newest first. */
  static native String sessions();
  /** {id} or {error}. */
  static native String create();
  /** {id, title, cost} or {error}. */
  static native String session(String id);
  /** The message log, same shape as GET /session/:id/message. */
  static native String messages(String id);
  /** Run one turn to the end; events go to cb. files: attached images (absolute paths). */
  static native void prompt(String id, String text, String model, String effort, String[] files, Callback cb);
  static native void abort(String id);
  /** "" or an error. */
  static native String rename(String id, String title);
  /** "" or an error; refuses while the chat is running. */
  static native String remove(String id);
}
