# Cross-compile for Android arm64 using the host clang + NDK sysroot.
#
# The NDK ships an x86_64 clang binary, which cannot run on arm64 hosts
# ("Illegal instruction"). This toolchain uses the host clang (any arch)
# with the NDK's target sysroot, libc++ and compiler-rt instead.
#
# Requires SHAMAN_NDK (set by build-apk.sh) to a side-by-side NDK install.
set(CMAKE_SYSTEM_NAME Linux)  # cross-compile; the target triple below is Android
set(CMAKE_SYSTEM_PROCESSOR aarch64)

get_filename_component(NDK "$ENV{SHAMAN_NDK}" ABSOLUTE)
if(NOT NDK)
  message(FATAL_ERROR "SHAMAN_NDK must point at an Android NDK install")
endif()
set(NDK_SYSROOT "${NDK}/toolchains/llvm/prebuilt/linux-x86_64/sysroot")
file(GLOB NDK_CLANG_DIRS "${NDK}/toolchains/llvm/prebuilt/linux-x86_64/lib/clang/*")
list(SORT NDK_CLANG_DIRS COMPARE NATURAL)
list(GET NDK_CLANG_DIRS 0 NDK_CLANG_RESOURCE_DIR)  # lowest version: matches the NDK's own runtime set

set(CMAKE_C_COMPILER clang)
set(CMAKE_CXX_COMPILER clang++)
set(CMAKE_C_COMPILER_TARGET aarch64-linux-android24)
set(CMAKE_CXX_COMPILER_TARGET aarch64-linux-android24)
set(CMAKE_SYSROOT "${NDK_SYSROOT}")

set(_ndk_flags "-stdlib=libc++ -fno-emulated-tls -ftls-model=global-dynamic -nostdinc++ -isystem ${NDK_SYSROOT}/usr/include/c++/v1 -fuse-ld=lld --rtlib=compiler-rt -resource-dir=${NDK_CLANG_RESOURCE_DIR}")
set(CMAKE_C_FLAGS_INIT "${_ndk_flags}")
set(CMAKE_CXX_FLAGS_INIT "${_ndk_flags}")
set(CMAKE_EXE_LINKER_FLAGS_INIT "-L${NDK_SYSROOT}/usr/lib/aarch64-linux-android -lunwind")
# Per-API lib dir first: it holds the libc.so/libm.so/libdl.so stubs. Without it,
# the linker finds libc.a and statically links bionic (scudo/gwp_asan/TLS mess).
set(CMAKE_SHARED_LINKER_FLAGS_INIT "-L${NDK_SYSROOT}/usr/lib/aarch64-linux-android/24 -L${NDK_SYSROOT}/usr/lib/aarch64-linux-android -lunwind")

set(CMAKE_FIND_ROOT_PATH "${CMAKE_SYSROOT}")
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)
