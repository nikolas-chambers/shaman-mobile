// Android JNI wrapper: translates the portable probe ABI for NativeCore.java.
#include <jni.h>

#include <string>

#include "../shaman_probe.h"

extern "C" JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeCore_version(JNIEnv* env, jclass) {
  return env->NewStringUTF(shaman_probe_version());
}

extern "C" JNIEXPORT jint JNICALL Java_dev_shaman_mobile_NativeCore_builtinProviders(JNIEnv*, jclass) {
  return jint(shaman_probe_providers());
}

extern "C" JNIEXPORT jint JNICALL Java_dev_shaman_mobile_NativeCore_builtinModels(JNIEnv*, jclass) {
  return jint(shaman_probe_models());
}

extern "C" JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeCore_catalog(JNIEnv* env, jclass, jstring curated) {
  const char* json = curated ? env->GetStringUTFChars(curated, nullptr) : nullptr;
  std::string out = shaman_probe_catalog_merged(json);
  if (json) env->ReleaseStringUTFChars(curated, json);
  return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT jint JNICALL Java_dev_shaman_mobile_NativeCore_mergedModels(JNIEnv* env, jclass, jstring curated) {
  const char* json = curated ? env->GetStringUTFChars(curated, nullptr) : nullptr;
  int n = shaman_probe_models_merged(json);
  if (json) env->ReleaseStringUTFChars(curated, json);
  return jint(n);
}
