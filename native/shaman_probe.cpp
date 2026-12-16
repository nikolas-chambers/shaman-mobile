// Portable probe into the shaman C++ core: no I/O, no network, no config.
// Compiled for every platform; wrappers (JNI, Obj-C++) only translate types.
#include "shaman_probe.h"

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

extern "C" int shaman_probe_models(void) {
  int n = 0;
  for (auto& p : shaman::provider::builtin()) n += int(p.models.size());
  return n;
}
