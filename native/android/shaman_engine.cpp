// Native shaman: the same agent the CLI runs, inside the app (NativeEngine.java).
//
// One cli::App for the phone's workspace, one live Runner per chat. prompt() blocks its calling
// (Java background) thread and reports progress through a Java callback with the same event
// names and fields as `shaman serve`'s SSE stream, so the app renders both the same way.
// Permission requests and questions block the agent until the user answers in the chat.
#include <jni.h>

#include <atomic>
#include <cstdlib>
#include <filesystem>
#include <map>
#include <memory>
#include <mutex>

#include "shaman/cli/app.hpp"
#include "shaman/core/id.hpp"
#include "shaman/core/log.hpp"
#include "shaman/llm/message.hpp"
#include "shaman/permission/permission.hpp"
#include "shaman/session/runner.hpp"
#include "shaman_jni_env.hpp"

namespace fs = std::filesystem;
using namespace shaman;
using shaman::jni::jstr;
using shaman::jni::utf8;

namespace {

struct Live {
  std::unique_ptr<session::Runner> runner;
  std::atomic<bool> cancel{false};
  std::mutex busy;
};

std::mutex g_mu;
std::unique_ptr<cli::App> g_app;
std::map<std::string, std::unique_ptr<Live>> g_live;
std::mutex g_cb_mu;
std::map<std::string, jobject> g_callbacks;  // session -> callback (tools may ask from worker threads)

jobject callback_for(const std::string& sid) {
  std::lock_guard lock(g_cb_mu);
  auto it = g_callbacks.find(sid);
  return it == g_callbacks.end() ? nullptr : it->second;
}

// Call cb.<name>(String) -> String on the current thread.
std::string call(jobject cb, const char* name, const std::string& arg) {
  if (!cb) return "";
  JNIEnv* e = jni::env();
  jclass cls = e->GetObjectClass(cb);
  jmethodID m = e->GetMethodID(cls, name, "(Ljava/lang/String;)Ljava/lang/String;");
  jstring a = jstr(e, arg);
  auto r = jstring(e->CallObjectMethod(cb, m, a));
  if (e->ExceptionCheck()) e->ExceptionClear();
  std::string out = utf8(e, r);
  e->DeleteLocalRef(a);
  if (r) e->DeleteLocalRef(r);
  e->DeleteLocalRef(cls);
  return out;
}

void emit(jobject cb, const std::string& type, Json data, const std::string& sid) {
  if (!cb) return;
  data["session"] = sid;
  JNIEnv* e = jni::env();
  jclass cls = e->GetObjectClass(cb);
  jmethodID m = e->GetMethodID(cls, "event", "(Ljava/lang/String;Ljava/lang/String;)V");
  jstring t = jstr(e, type), d = jstr(e, data.dump(-1, ' ', false, Json::error_handler_t::replace));
  e->CallVoidMethod(cb, m, t, d);
  if (e->ExceptionCheck()) e->ExceptionClear();
  e->DeleteLocalRef(t);
  e->DeleteLocalRef(d);
  e->DeleteLocalRef(cls);
}

class Events final : public session::Events {
 public:
  Events(jobject cb, std::string sid) : cb_(cb), sid_(std::move(sid)) {}
  void text(std::string_view t) override { emit(cb_, "text", {{"text", t}}, sid_); }
  void reasoning(std::string_view t) override { emit(cb_, "reasoning", {{"text", t}}, sid_); }
  void tool_start(const llm::ToolCallPart& c) override {
    emit(cb_, "tool_start", {{"id", c.id}, {"name", c.name}, {"input", c.input}}, sid_);
  }
  void tool_end(const llm::ToolCallPart& c, const tool::Output& o) override {
    Json j = {{"id", c.id}, {"name", c.name}, {"title", o.title}, {"is_error", o.is_error}, {"output", o.text}};
    if (!o.diff.empty()) j["diff"] = o.diff;
    for (auto& i : o.images) j["images"].push_back({{"media_type", i.media_type}, {"data", i.data}});
    emit(cb_, "tool_end", j, sid_);
  }
  void step_end(int step, const llm::Usage& u, const std::string& model) override {
    emit(cb_, "step", {{"step", step}, {"model", model}, {"input_tokens", u.input}, {"output_tokens", u.output}}, sid_);
  }
  void notice(std::string_view n) override { emit(cb_, "notice", {{"text", n}}, sid_); }

 private:
  jobject cb_;
  std::string sid_;
};

// Ask the user; tools can call this from worker threads, so look the callback up by session.
permission::Reply ask(const std::string& sid, const permission::Request& r) {
  jobject cb = callback_for(sid);
  if (!cb) return permission::Reply::reject;
  Json ev = {{"id", make_id("per")}, {"session", sid}, {"permission", r.permission}, {"subject", r.subject}, {"title", r.title}};
  auto reply = call(cb, "ask", ev.dump());
  return reply == "always" ? permission::Reply::always : reply == "once" ? permission::Reply::once : permission::Reply::reject;
}

Result<std::string> question(const std::string& sid, const tool::Question& q) {
  jobject cb = callback_for(sid);
  Json ev = {{"id", make_id("qst")}, {"session", sid}, {"question", q.question}, {"options", q.options}, {"multiple", q.multiple}};
  auto answer = cb ? call(cb, "question", ev.dump()) : "";
  if (answer.empty()) return fail("the user did not answer; make a sensible choice and continue");
  return answer;
}

Live& live(const std::string& sid) {
  std::lock_guard lock(g_mu);
  auto& l = g_live[sid];
  if (!l) {
    l = std::make_unique<Live>();
    auto asker = [sid](const permission::Request& r) { return ask(sid, r); };
    auto q = [sid](const tool::Question& qq) { return question(sid, qq); };
    l->runner = std::make_unique<session::Runner>(g_app->services(asker, &l->cancel, false, q));
  }
  return *l;
}

std::string error_json(const std::string& m) { return Json{{"error", m}}.dump(); }

}  // namespace

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
  JNIEnv* e = nullptr;
  if (vm->GetEnv(reinterpret_cast<void**>(&e), JNI_VERSION_1_6) != JNI_OK) return -1;
  jni::init(vm, e);
  return JNI_VERSION_1_6;
}

// home: private dir for config, sessions and logs. workspace: the project the agent works in.
// env: "KEY=value" lines (provider API keys). Returns "" or an error message.
JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeEngine_init(JNIEnv* e, jclass, jstring home, jstring workspace, jstring env) {
  std::lock_guard lock(g_mu);
  try {
    auto h = utf8(e, home), w = utf8(e, workspace);
    std::error_code ec;
    fs::create_directories(fs::path(h) / "tmp", ec);
    fs::create_directories(w, ec);
    setenv("HOME", h.c_str(), 1);
    setenv("SHAMAN_HOME", h.c_str(), 1);
    setenv("TMPDIR", (h + "/tmp").c_str(), 1);
    setenv("SHAMAN_NO_UPDATE_CHECK", "1", 1);
    std::string lines = utf8(e, env), line;
    for (size_t i = 0; i <= lines.size(); ++i) {
      if (i == lines.size() || lines[i] == '\n') {
        if (auto eq = line.find('='); eq != std::string::npos && eq > 0) {
          auto v = line.substr(eq + 1);
          if (v.empty()) unsetenv(line.substr(0, eq).c_str());
          else setenv(line.substr(0, eq).c_str(), v.c_str(), 1);
        }
        line.clear();
      } else {
        line += lines[i];
      }
    }
    g_live.clear();  // keys may have changed: runners are rebuilt on next use
    auto app = cli::App::create(w, true);
    if (!app) return jstr(e, app.error().message);
    g_app = std::move(*app);
    return jstr(e, "");
  } catch (const std::exception& x) {
    return jstr(e, std::string("engine error: ") + x.what());
  }
}

JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeEngine_sessions(JNIEnv* e, jclass) {
  if (!g_app) return jstr(e, "[]");
  Json out = Json::array();
  for (auto& s : g_app->store->list())
    out.push_back({{"id", s.id}, {"title", s.title}, {"updated", s.updated}, {"created", s.created}});
  return jstr(e, out.dump());
}

JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeEngine_create(JNIEnv* e, jclass) {
  if (!g_app) return jstr(e, error_json("engine not started"));
  auto info = g_app->store->create(g_app->config.default_agent, "");
  if (!info) return jstr(e, error_json(info.error().message));
  return jstr(e, Json{{"id", info->id}}.dump());
}

JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeEngine_session(JNIEnv* e, jclass, jstring id) {
  if (!g_app) return jstr(e, error_json("engine not started"));
  auto info = g_app->store->get(utf8(e, id));
  if (!info) return jstr(e, error_json(info.error().message));
  return jstr(e, Json{{"id", info->id}, {"title", info->title}, {"cost", info->cost}}.dump());
}

JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeEngine_messages(JNIEnv* e, jclass, jstring id) {
  if (!g_app) return jstr(e, "[]");
  auto ms = g_app->store->messages(utf8(e, id));
  Json out = Json::array();
  if (ms)
    for (auto& m : *ms) out.push_back(llm::to_json(m));
  return jstr(e, out.dump(-1, ' ', false, Json::error_handler_t::replace));
}

// Runs one turn; blocks until it ends. Events go to cb.event(type, json); permission requests to
// cb.ask(json) -> "once"/"always"/"reject"; questions to cb.question(json) -> answer.
JNIEXPORT void JNICALL Java_dev_shaman_mobile_NativeEngine_prompt(JNIEnv* e, jclass, jstring id, jstring text, jstring model,
                                                                  jstring effort, jobjectArray files, jobject cb) {
  std::string sid = utf8(e, id);
  jobject gcb = e->NewGlobalRef(cb);
  auto done = [&](const std::string& type, Json data) { emit(gcb, type, std::move(data), sid); };
  try {
    if (!g_app) {
      done("error", {{"message", "native shaman is not set up: add a provider key under Connections"}});
      e->DeleteGlobalRef(gcb);
      return;
    }
    auto info = g_app->store->get(sid);
    if (!info) {
      done("error", {{"message", info.error().message}});
      e->DeleteGlobalRef(gcb);
      return;
    }
    auto& l = live(sid);
    std::unique_lock busy(l.busy, std::try_to_lock);
    if (!busy) {
      done("error", {{"message", "this chat is still working on the previous reply"}});
      e->DeleteGlobalRef(gcb);
      return;
    }
    {
      std::lock_guard lock(g_cb_mu);
      g_callbacks[sid] = gcb;
    }
    if (auto ef = utf8(e, effort); !ef.empty()) l.runner->set_effort(ef);
    session::PromptOptions po;
    if (auto m = utf8(e, model); !m.empty()) po.model = m;
    for (jsize i = 0, n = files ? e->GetArrayLength(files) : 0; i < n; ++i) {  // attached photos (paths in app storage)
      auto f = jstring(e->GetObjectArrayElement(files, i));
      po.attachments.push_back(utf8(e, f));
      e->DeleteLocalRef(f);
    }
    l.cancel = false;
    Events ev(gcb, sid);
    auto r = l.runner->prompt(*info, utf8(e, text), ev, po);
    {
      std::lock_guard lock(g_cb_mu);
      g_callbacks.erase(sid);
    }
    if (r)
      done("done", {{"text", *r}, {"agent", info->agent}, {"cost", info->cost}, {"input_tokens", info->usage.input},
                    {"output_tokens", info->usage.output}});
    else
      done("error", {{"message", r.error().message}});
  } catch (const std::exception& x) {
    {
      std::lock_guard lock(g_cb_mu);
      g_callbacks.erase(sid);
    }
    done("error", {{"message", std::string("engine error: ") + x.what()}});
  }
  e->DeleteGlobalRef(gcb);
}

JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeEngine_rename(JNIEnv* e, jclass, jstring id, jstring title) {
  if (!g_app) return jstr(e, "engine not started");
  auto info = g_app->store->get(utf8(e, id));
  if (!info) return jstr(e, info.error().message);
  info->title = utf8(e, title);
  auto r = g_app->store->save(*info);
  return jstr(e, r ? "" : r.error().message);
}

JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeEngine_remove(JNIEnv* e, jclass, jstring id) {
  if (!g_app) return jstr(e, "engine not started");
  auto sid = utf8(e, id);
  if (sid.empty() || sid.find('/') != std::string::npos || sid.find("..") != std::string::npos) return jstr(e, "bad id");
  {
    std::lock_guard lock(g_mu);
    if (auto it = g_live.find(sid); it != g_live.end()) {
      std::unique_lock busy(it->second->busy, std::try_to_lock);
      if (!busy) return jstr(e, "this chat is still running");
      busy.unlock();
      g_live.erase(it);
    }
  }
  std::error_code ec;
  fs::remove_all(g_app->store->dir() / sid, ec);
  return jstr(e, ec ? ec.message() : "");
}

JNIEXPORT void JNICALL Java_dev_shaman_mobile_NativeEngine_abort(JNIEnv* e, jclass, jstring id) {
  std::lock_guard lock(g_mu);
  if (auto it = g_live.find(utf8(e, id)); it != g_live.end()) it->second->cancel = true;
}

}  // extern "C"
