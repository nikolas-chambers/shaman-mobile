# shaman's C++ core for Android (arm64-v8a): the model-catalog probe plus native shaman, the
# same agent the CLI runs (NativeEngine.java). All of shaman-cli's sources are built except the
# parts that need libcurl or OpenSSL: HTTP goes through Java (shaman_http_jni.cpp), MCP OAuth and
# the self-updater are left out. Only JNI entry points are exported, so --gc-sections drops the
# CLI-only code that nothing reaches.
#
# SHAMAN_CLI_DIR: shaman-cli checkout. SHAMAN_DEPS_INCLUDE: dir with nlohmann/json.hpp.
cmake_minimum_required(VERSION 3.22)
project(shaman_jni CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT SHAMAN_CLI_DIR)
  message(FATAL_ERROR "SHAMAN_CLI_DIR must point at a shaman-cli checkout")
endif()
if(NOT SHAMAN_DEPS_INCLUDE)
  message(FATAL_ERROR "SHAMAN_DEPS_INCLUDE must contain nlohmann/json.hpp")
endif()

set(SRC ${SHAMAN_CLI_DIR}/src)
file(GLOB_RECURSE CORE_SOURCES ${SRC}/shaman/*.cpp)
list(FILTER CORE_SOURCES EXCLUDE REGEX "_win\\.cpp$")
list(FILTER CORE_SOURCES EXCLUDE REGEX "/shaman/(http/http|mcp/oauth|update/update)\\.cpp$")  # curl / OpenSSL
list(FILTER CORE_SOURCES EXCLUDE REGEX "/shaman/(server|tui|acp)/")                             # desktop front ends
list(FILTER CORE_SOURCES EXCLUDE REGEX "/shaman/cli/(main|args|cmd_[a-z]+|render)\\.cpp$")       # keep cli/app.cpp

# Built-in skills (skills/*/SKILL.md) are compiled in, as in the CLI.
set(SKILLS_CPP ${CMAKE_BINARY_DIR}/generated/skills.cpp)
add_custom_command(
  OUTPUT ${SKILLS_CPP}
  COMMAND ${CMAKE_COMMAND} -DSRC=${SHAMAN_CLI_DIR}/skills -DOUT=${SKILLS_CPP} -P ${SHAMAN_CLI_DIR}/cmake/embed_skills.cmake
  DEPENDS ${SHAMAN_CLI_DIR}/cmake/embed_skills.cmake
  COMMENT "Embedding built-in skills")

add_library(shaman_jni SHARED
  ../shaman_probe.cpp
  shaman_jni.cpp
  shaman_http_jni.cpp
  shaman_engine.cpp
  shaman_android_stubs.cpp
  ${CORE_SOURCES}
  ${SKILLS_CPP}
)

target_include_directories(shaman_jni PRIVATE ${SRC} ${SHAMAN_DEPS_INCLUDE} ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(shaman_jni PRIVATE -ffunction-sections -fdata-sections -fvisibility=hidden
                       -fvisibility-inlines-hidden -Wall -Wextra -Wno-unused-parameter)
target_link_options(shaman_jni PRIVATE -Wl,--gc-sections -Wl,--no-undefined)  # a missing symbol fails here, not at app start
target_link_libraries(shaman_jni PRIVATE m dl log)
