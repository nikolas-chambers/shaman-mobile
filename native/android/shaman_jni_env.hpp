// JVM access shared by the HTTP bridge and the engine.
#pragma once

#include <jni.h>

#include <string>

namespace shaman::jni {

void init(JavaVM* vm, JNIEnv* env);  // from JNI_OnLoad: caches classes native threads can't look up
JavaVM* vm();
JNIEnv* env();                        // this thread's env, attaching it if needed
std::string utf8(JNIEnv* e, jstring s);
jstring jstr(JNIEnv* e, const std::string& s);  // proper UTF-8 (NewStringUTF is modified UTF-8)

}  // namespace shaman::jni
