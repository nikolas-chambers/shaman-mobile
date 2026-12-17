package dev.shaman.mobile;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * HTTP for the native engine (shaman_http_jni.cpp). Called from native threads; never throws:
 * failures land in {@link Conn#error} so C++ can turn them into shaman errors.
 */
final class NativeHttp {
  private NativeHttp() {}

  static final class Conn {
    int status;
    String[] headers = new String[0];  // name, value, name, value...
    String error = "";
    private HttpURLConnection c;
    private InputStream in;
    private final byte[] buf = new byte[16384];

    /** Next body chunk, or null at the end. Error bodies are readable too. */
    byte[] read() {
      if (in == null) return null;
      try {
        int n = in.read(buf);
        if (n < 0) return null;
        byte[] out = new byte[n];
        System.arraycopy(buf, 0, out, 0, n);
        return out;
      } catch (Exception e) {
        error = e.getClass().getSimpleName() + ": " + e.getMessage();
        return null;
      }
    }

    void close() {
      try { if (in != null) in.close(); } catch (Exception ignored) {}
      if (c != null) c.disconnect();
    }
  }

  static Conn open(String method, String url, String[] headers, byte[] body, int timeoutS) {
    Conn r = new Conn();
    try {
      HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
      r.c = c;
      c.setRequestMethod(method);
      c.setConnectTimeout(15000);
      c.setReadTimeout(Math.max(1, timeoutS) * 1000);
      c.setInstanceFollowRedirects(true);
      for (int i = 0; i + 1 < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
      if (body != null) {
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(body.length);
        try (OutputStream out = c.getOutputStream()) {
          out.write(body);
        }
      }
      r.status = c.getResponseCode();
      List<String> hs = new ArrayList<>();
      for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet()) {
        if (h.getKey() == null) continue;  // the status line
        for (String v : h.getValue()) {
          hs.add(h.getKey());
          hs.add(v);
        }
      }
      r.headers = hs.toArray(new String[0]);
      r.in = r.status >= 400 ? c.getErrorStream() : c.getInputStream();
    } catch (Exception e) {
      r.error = e.getClass().getSimpleName() + ": " + e.getMessage();
    }
    return r;
  }
}
