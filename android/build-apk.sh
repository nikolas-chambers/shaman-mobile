#!/usr/bin/env bash
# Build a signed shaman-mobile APK without Gradle: NDK/CMake for the native
# core, javac + d8 + aapt2 + zipalign + apksigner for the app.
#
#   ./build-apk.sh
#
# Environment (defaults in brackets):
#   ANDROID_HOME        Android SDK            [~/android-sdk]
#   SHAMAN_CLI_DIR      shaman-cli checkout   [~/nikc/repos/shaman-cli]
#   SHAMAN_DEPS_INCLUDE dir with nlohmann/json.hpp [auto-detect]
set -euo pipefail
cd "$(dirname "$0")"

ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
# Prefer a pinned submodule (third_party/shaman-cli), then an explicit env
# path, then a sibling checkout. shaman-cli is the dependency; never embed
# this app repo into shaman-cli.
if [ -z "${SHAMAN_CLI_DIR:-}" ] && [ -f ../third_party/shaman-cli/CMakeLists.txt ]; then
  SHAMAN_CLI_DIR=../third_party/shaman-cli
fi
SHAMAN_CLI_DIR="${SHAMAN_CLI_DIR:-$HOME/nikc/repos/shaman-cli}"
BT="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
PLATFORM="$(ls -d "$ANDROID_HOME"/platforms/android-* | sort -V | tail -1)"
NDK="$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)"
JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
if [ -z "${SHAMAN_DEPS_INCLUDE:-}" ]; then
  for d in /tmp/opencode/shaman-deps/prefix/usr/include "$SHAMAN_CLI_DIR/deps/include"; do
    [ -f "$d/nlohmann/json.hpp" ] && SHAMAN_DEPS_INCLUDE="$d" && break
  done
fi
[ -f "$SHAMAN_CLI_DIR/CMakeLists.txt" ] || { echo "shaman-cli not found: $SHAMAN_CLI_DIR"; exit 2; }
[ -n "${SHAMAN_DEPS_INCLUDE:-}" ] || { echo "nlohmann/json.hpp not found (set SHAMAN_DEPS_INCLUDE)"; exit 2; }

# Google ships x86_64 build-tools; an SDK may mix in arm64 ones. Run each natively, or under
# qemu user-mode only when it is an x86_64 ELF (e_machine 0x3e) on an arm64 host.
run_tool() {
  local machine
  machine="$(od -An -tx1 -j18 -N1 "$1" 2>/dev/null | tr -d ' ')"
  if [ "$(uname -m)" = aarch64 ] && [ "$machine" = 3e ] && command -v qemu-x86_64-static >/dev/null; then
    qemu-x86_64-static "$@"
  else
    "$@"
  fi
}

# Stable signing key outside the build dir, so updates install over the old app.
KEYSTORE="${SHAMAN_DEBUG_KEYSTORE:-$HOME/.android/shaman-debug.keystore}"
mkdir -p "$(dirname "$KEYSTORE")"

OUT=build-apk
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/lib/arm64-v8a"

echo "== native core (NDK $(basename "$NDK"), arm64-v8a) =="
TOOLCHAIN="$(cd ../native/android && pwd)/arm64-toolchain.cmake"
# The native build lives outside $OUT so it stays incremental: the full core is ~100 files.
NATIVE=build-native
SHAMAN_NDK="$NDK" cmake -S ../native/android -B "$NATIVE" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DCMAKE_BUILD_TYPE=Release \
  -DSHAMAN_CLI_DIR="$SHAMAN_CLI_DIR" -DSHAMAN_DEPS_INCLUDE="$SHAMAN_DEPS_INCLUDE" >/dev/null
cmake --build "$NATIVE" -j "${JOBS:-2}"  # proot hosts: keep parallelism low
cp "$NATIVE/libshaman_jni.so" "$OUT/lib/arm64-v8a/"
# libc++ is shared (the NDK standard): package it next to our library.
cp "$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$OUT/lib/arm64-v8a/"
# Some NDKs ship libc++ with debug info (9 MB vs 2 MB): strip what we package.
STRIP="$(command -v llvm-strip || true)"
[ -n "$STRIP" ] && "$STRIP" --strip-unneeded "$OUT"/lib/arm64-v8a/*.so

echo "== java =="
find app/src/main/java -name '*.java' > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" --release 17 -cp "$PLATFORM/android.jar" -d "$OUT/classes" @"$OUT/sources.txt"

echo "== dex =="
"$BT/d8" --release --min-api 24 --lib "$PLATFORM/android.jar" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "== package =="
run_tool "$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
run_tool "$BT/aapt2" link -o "$OUT/base.apk" --manifest app/src/main/AndroidManifest.xml \
  -I "$PLATFORM/android.jar" -A app/src/main/assets --min-sdk-version 24 --target-sdk-version 35 -R "$OUT/res.zip" --auto-add-overlay \
  --debug-mode  # debuggable: DebugLog writes Download/nikc/shaman-mobile/logs (drop for a release build)

cd "$OUT"
cp base.apk unsigned.apk
zip -q -j unsigned.apk dex/classes.dex
zip -q -r unsigned.apk lib/
run_tool "$BT/zipalign" -P 16 -f 4 unsigned.apk aligned.apk  # 16 KB page alignment for Android 15+

if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=shaman-mobile" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out shaman-mobile-debug.apk aligned.apk
"$BT/apksigner" verify --print-certs shaman-mobile-debug.apk | head -2
cd - >/dev/null

ls -lh "$OUT/shaman-mobile-debug.apk"
echo "APK: $(pwd)/$OUT/shaman-mobile-debug.apk"
