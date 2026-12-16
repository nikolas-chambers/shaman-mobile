// Portable probe into the shaman C++ core: no I/O, no network, no config.
// Compiled for every platform; wrappers (JNI, Obj-C++) only translate types.
#include "shaman_probe.h"

#include "shaman/provider/catalog.hpp"
#include "shaman/version.hpp"

extern "C" const char* shaman_probe_version(void) { return shaman::kVersion; }

extern "C" int shaman_probe_providers(void) { return int(shaman::provider::builtin().size()); }

extern "C" int shaman_probe_models(void) {
  int n = 0;
  for (auto& p : shaman::provider::builtin()) n += int(p.models.size());
  return n;
}
