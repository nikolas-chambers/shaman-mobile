// Android JNI wrapper: translates the portable probe ABI for NativeCore.java.
#include <jni.h>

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

extern "C" JNIEXPORT jstring JNICALL Java_dev_shaman_mobile_NativeCore_catalog(JNIEnv* env, jclass) {
  return env->NewStringUTF(shaman_probe_catalog());
}
