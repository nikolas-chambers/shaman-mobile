// shaman::http on Android: requests go through Java's HttpURLConnection (NativeHttp.java), so the
// engine uses the phone's own TLS, certificate store, proxy and VPN, and the APK carries no curl or
// OpenSSL. Works from any native thread: threads are attached to the JVM on first use and
// detached when they exit.
#include <jni.h>
#include <pthread.h>

#include <chrono>

#include "shaman/core/log.hpp"
#include "shaman/core/strings.hpp"
#include "shaman/http/http.hpp"
#include "shaman_jni_env.hpp"

namespace shaman::jni {
namespace {
JavaVM* g_vm = nullptr;
jclass g_http = nullptr;   // dev.shaman.mobile.NativeHttp
jclass g_conn = nullptr;   // dev.shaman.mobile.NativeHttp$Conn
jmethodID g_open = nullptr, g_read = nullptr, g_close = nullptr;
jfieldID g_status = nullptr, g_headers = nullptr, g_error = nullptr;
pthread_key_t g_key;

void detach(void*) {
  if (g_vm) g_vm->DetachCurrentThread();
}
}  // namespace

void init(JavaVM* vm, JNIEnv* env) {
  g_vm = vm;
  pthread_key_create(&g_key, detach);
  // Classes must be resolved here: on native threads FindClass only sees system classes.
  jclass http = env->FindClass("dev/shaman/mobile/NativeHttp");
  jclass conn = http ? env->FindClass("dev/shaman/mobile/NativeHttp$Conn") : nullptr;
  if (!http || !conn) {  // never crash the app at load: requests will just fail
    env->ExceptionClear();
    return;
  }
  g_http = jclass(env->NewGlobalRef(http));
  g_conn = jclass(env->NewGlobalRef(conn));
  g_open = env->GetStaticMethodID(g_http, "open",
                                  "(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;[BI)Ldev/shaman/mobile/NativeHttp$Conn;");
  g_read = env->GetMethodID(g_conn, "read", "()[B");
  g_close = env->GetMethodID(g_conn, "close", "()V");
  g_status = env->GetFieldID(g_conn, "status", "I");
  g_headers = env->GetFieldID(g_conn, "headers", "[Ljava/lang/String;");
  g_error = env->GetFieldID(g_conn, "error", "Ljava/lang/String;");
}

JavaVM* vm() { return g_vm; }

JNIEnv* env() {
  JNIEnv* e = nullptr;
  if (g_vm->GetEnv(reinterpret_cast<void**>(&e), JNI_VERSION_1_6) == JNI_OK) return e;
  g_vm->AttachCurrentThread(&e, nullptr);
  pthread_setspecific(g_key, e);  // non-null value: detach() runs at thread exit
  return e;
}

std::string utf8(JNIEnv* e, jstring s) {
  if (!s) return "";
  const char* c = e->GetStringUTFChars(s, nullptr);
  std::string out(c ? c : "");
  if (c) e->ReleaseStringUTFChars(s, c);
  return out;
}

jstring jstr(JNIEnv* e, const std::string& s) {
  // NewStringUTF wants modified UTF-8; go through a byte array + String(bytes, UTF_8) for safety.
  jbyteArray bytes = e->NewByteArray(jsize(s.size()));
  e->SetByteArrayRegion(bytes, 0, jsize(s.size()), reinterpret_cast<const jbyte*>(s.data()));
  jclass cls = e->FindClass("java/lang/String");
  jmethodID ctor = e->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
  jstring utf8 = e->NewStringUTF("UTF-8");
  auto out = jstring(e->NewObject(cls, ctor, bytes, utf8));
  e->DeleteLocalRef(bytes);
  e->DeleteLocalRef(utf8);
  e->DeleteLocalRef(cls);
  return out;
}

}  // namespace shaman::jni

namespace shaman::http {
namespace {

Result<Response> perform(const Request& req, const std::function<bool(std::string_view)>* on_data) {
  using namespace shaman::jni;
  if (!g_open) return fail("network bridge unavailable");
  JNIEnv* e = env();
  e->PushLocalFrame(64);
  jobjectArray hs = e->NewObjectArray(jsize(req.headers.size() * 2), e->FindClass("java/lang/String"), nullptr);
  for (size_t i = 0; i < req.headers.size(); ++i) {
    e->SetObjectArrayElement(hs, jsize(2 * i), jstr(e, req.headers[i].first));
    e->SetObjectArrayElement(hs, jsize(2 * i + 1), jstr(e, req.headers[i].second));
  }
  jbyteArray body = nullptr;
  if (!req.body.empty() || req.method == "POST" || req.method == "PUT" || req.method == "PATCH") {
    body = e->NewByteArray(jsize(req.body.size()));
    e->SetByteArrayRegion(body, 0, jsize(req.body.size()), reinterpret_cast<const jbyte*>(req.body.data()));
  }
  auto t0 = std::chrono::steady_clock::now();
  log::debug(log::Cat::http, "{} {} ({} bytes)", req.method, req.url, req.body.size());
  jobject conn = e->CallStaticObjectMethod(g_http, g_open, jstr(e, req.method), jstr(e, req.url), hs, body, jint(req.timeout_s));
  Response res;
  auto err = utf8(e, jstring(e->GetObjectField(conn, g_error)));
  if (!err.empty()) {
    e->PopLocalFrame(nullptr);
    if (req.cancel && req.cancel->load()) return fail("cancelled");
    Error x{"network error: " + err, 0, true};
    // Java reports the exception class: connect/DNS/timeouts mean "move on to another model fast".
    x.unreachable = err.find("ConnectException") != std::string::npos || err.find("UnknownHost") != std::string::npos ||
                    err.find("SocketTimeout") != std::string::npos || err.find("SSLHandshake") != std::string::npos ||
                    err.find("NoRouteToHost") != std::string::npos;
    return std::unexpected(std::move(x));
  }
  res.status = e->GetIntField(conn, g_status);
  if (auto arr = jobjectArray(e->GetObjectField(conn, g_headers))) {
    for (jsize i = 0; i + 1 < e->GetArrayLength(arr); i += 2)
      res.headers.emplace_back(str::lower(utf8(e, jstring(e->GetObjectArrayElement(arr, i)))),
                               utf8(e, jstring(e->GetObjectArrayElement(arr, i + 1))));
  }
  bool stream_ok = on_data && res.status >= 200 && res.status < 300;
  bool aborted = false;
  while (true) {
    if (req.cancel && req.cancel->load()) {
      aborted = true;
      break;
    }
    auto chunk = jbyteArray(e->CallObjectMethod(conn, g_read));
    if (e->ExceptionCheck()) {
      e->ExceptionClear();
      break;
    }
    if (!chunk) break;
    jsize n = e->GetArrayLength(chunk);
    std::string data(size_t(n), '\0');
    e->GetByteArrayRegion(chunk, 0, n, reinterpret_cast<jbyte*>(data.data()));
    e->DeleteLocalRef(chunk);
    if (stream_ok) {
      if (!(*on_data)(data)) {
        aborted = true;
        break;
      }
    } else {
      res.body += data;
    }
  }
  e->CallVoidMethod(conn, g_close);
  err = utf8(e, jstring(e->GetObjectField(conn, g_error)));  // a read that failed midway
  e->PopLocalFrame(nullptr);
  auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
  log::debug(log::Cat::http, "{} {} -> {} in {}ms", req.method, req.url, res.status, ms);
  if (req.cancel && req.cancel->load()) return fail("cancelled");
  if (!aborted && !err.empty()) return fail("network error: " + err, 0, true);
  return res;
}

}  // namespace

Result<Response> send(const Request& req) { return perform(req, nullptr); }

Result<Response> stream(const Request& req, const std::function<bool(std::string_view)>& on_data) {
  return perform(req, &on_data);
}

// The helpers below are copied verbatim from shaman-cli's http.cpp (which needs libcurl).
std::string Response::header(const std::string& name) const {
  for (auto it = headers.rbegin(); it != headers.rend(); ++it)
    if (it->first == name) return it->second;
  return "";
}

int Response::retry_after_s() const {
  auto number = [](const std::string& value) -> int {
    auto v = str::parse_int(value);
    if (!v) return 0;
    if (*v < 0) return 0;
    if (*v > 30 * 24 * 3600) return 30 * 24 * 3600;
    return int(*v);
  };
  if (auto v = header("retry-after"); !v.empty())
    if (int n = number(v); n > 0) return n;
  if (auto v = header("x-ratelimit-reset-after"); !v.empty())
    if (int n = number(v); n > 0) return n;
  if (auto v = header("x-ratelimit-reset"); !v.empty()) {
    if (auto at = str::parse_int(v); at && *at > 0) {
      auto now = std::chrono::duration_cast<std::chrono::seconds>(std::chrono::system_clock::now().time_since_epoch()).count();
      long long diff = *at - now;
      if (diff < 0) return 0;
      if (diff > 30 * 24 * 3600) return 30 * 24 * 3600;
      return int(diff);
    }
  }
  return 0;
}

std::string form(const std::vector<std::pair<std::string, std::string>>& fields) {
  std::string out;
  for (auto& [k, v] : fields) {
    if (!out.empty()) out += '&';
    out += str::url_encode(k) + "=" + str::url_encode(v);
  }
  return out;
}

}  // namespace shaman::http
