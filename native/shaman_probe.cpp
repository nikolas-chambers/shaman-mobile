// Portable probe into the shaman C++ core: no I/O, no network, no config.
// Compiled for every platform; wrappers (JNI, Obj-C++) only translate types.
#include "shaman_probe.h"

#include <algorithm>
#include <string>

#include "shaman/core/json.hpp"
#include "shaman/provider/catalog.hpp"
#include "shaman/version.hpp"

extern "C" const char* shaman_probe_version(void) { return shaman::kVersion; }

extern "C" int shaman_probe_providers(void) { return int(shaman::provider::builtin().size()); }

extern "C" const char* shaman_probe_catalog(void) {
  static std::string out;  // function-local static: no TLS (Android libc lacks emutls)
  shaman::Json list = shaman::Json::array();
  for (auto& p : shaman::provider::builtin()) {
    shaman::Json models = shaman::Json::array();
    for (auto& m : p.models)
      models.push_back({{"id", m.id},
                        {"name", m.name},
                        {"context", m.context},
                        {"output", m.output},
                        {"free", m.is_free},
                        {"costInput", m.cost_input},
                        {"costOutput", m.cost_output}});
    list.push_back({{"id", p.id}, {"name", p.name}, {"models", models}});
  }
  out = list.dump();
  return out.c_str();
}

static std::vector<shaman::provider::ProviderInfo> merged_providers(const char* curated_json) {
  auto list = shaman::provider::builtin();
  if (curated_json && *curated_json) {
    try {
      for (auto& e : shaman::Json::parse(curated_json)) {
        if (!e.is_object()) continue;
        std::string pid = e.value("provider", ""), mid = e.value("id", "");
        if (pid.empty() || mid.empty()) continue;
        auto p = std::ranges::find_if(list, [&](auto& x) { return x.id == pid; });
        if (p == list.end()) continue;  // only enrich providers the core knows
        auto m = std::ranges::find_if(p->models, [&](auto& x) { return x.id == mid; });
        shaman::provider::ModelInfo info = m != p->models.end() ? *m : shaman::provider::ModelInfo{mid, mid};
        if (e.contains("name") && e["name"].is_string()) info.name = e["name"];
        if (e.contains("context") && e["context"].is_number()) info.context = e["context"].get<int64_t>();
        if (e.contains("output") && e["output"].is_number()) info.output = e["output"].get<int64_t>();
        if (e.contains("timeout") && e["timeout"].is_number()) info.timeout_s = e["timeout"].get<int>();
        if (e.contains("vision") && e["vision"].is_boolean()) info.vision = e["vision"];
        if (e.contains("free") && e["free"].is_boolean()) info.is_free = e["free"];
        if (auto c = e.find("cost"); c != e.end() && c->is_object()) {
          info.cost_input = c->value("input", info.cost_input);
          info.cost_output = c->value("output", info.cost_output);
          info.cost_cache_read = c->value("cacheRead", info.cost_cache_read);
        }
        if (m != p->models.end()) *m = info;
        else p->models.push_back(info);
      }
    } catch (...) {
      // a malformed DB is ignored; the built-in catalog still renders
    }
  }
  return list;
}

extern "C" const char* shaman_probe_catalog_merged(const char* curated_json) {
  static std::string out;
  shaman::Json providers = shaman::Json::array();
  for (auto& p : merged_providers(curated_json)) {
    shaman::Json models = shaman::Json::array();
    for (auto& m : p.models)
      models.push_back({{"id", m.id}, {"name", m.name}, {"context", m.context}, {"output", m.output},
                        {"free", m.is_free}, {"costInput", m.cost_input}, {"costOutput", m.cost_output}});
    providers.push_back({{"id", p.id}, {"name", p.name}, {"models", models}});
  }
  out = providers.dump();
  return out.c_str();
}

extern "C" int shaman_probe_models_merged(const char* curated_json) {
  int n = 0;
  for (auto& p : merged_providers(curated_json)) n += int(p.models.size());
  return n;
}

extern "C" int shaman_probe_models(void) {
  int n = 0;
  for (auto& p : shaman::provider::builtin()) n += int(p.models.size());
  return n;
}
