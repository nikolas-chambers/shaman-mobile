#pragma once
// Portable shaman-core probe API shared by every platform wrapper
// (Android JNI today, iOS Obj-C++ later). Keep this ABI tiny and C-only.

#ifdef __cplusplus
extern "C" {
#endif

const char* shaman_probe_version(void);
int shaman_probe_providers(void);
int shaman_probe_models(void);
// JSON array of builtin providers with their models (id, name, context, output, free, cost).
const char* shaman_probe_catalog(void);
// Same catalog, with a curated JSON model DB (Models.dev shape) merged over it.
const char* shaman_probe_catalog_merged(const char* curated_json);
int shaman_probe_models_merged(const char* curated_json);

#ifdef __cplusplus
}
#endif
