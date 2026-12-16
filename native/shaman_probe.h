#pragma once
// Portable shaman-core probe API shared by every platform wrapper
// (Android JNI today, iOS Obj-C++ later). Keep this ABI tiny and C-only.

#ifdef __cplusplus
extern "C" {
#endif

const char* shaman_probe_version(void);
int shaman_probe_providers(void);
int shaman_probe_models(void);

#ifdef __cplusplus
}
#endif
