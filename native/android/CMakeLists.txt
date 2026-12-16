# Native shaman-core probe for Android (arm64-v8a).
#
# Links only the shaman-cli translation units the probe needs; unused
# functions (and their curl references) are dropped by --gc-sections.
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

add_library(shaman_jni SHARED
  ../shaman_probe.cpp
  shaman_jni.cpp
  shaman_http_stub.cpp
  ${SRC}/shaman/provider/catalog.cpp
  ${SRC}/shaman/provider/factory.cpp
  ${SRC}/shaman/provider/anthropic.cpp
  ${SRC}/shaman/provider/openai_chat.cpp
  ${SRC}/shaman/provider/openai_responses.cpp
  ${SRC}/shaman/http/sse.cpp
  ${SRC}/shaman/llm/message.cpp
  ${SRC}/shaman/core/paths.cpp
  ${SRC}/shaman/core/log.cpp
  ${SRC}/shaman/core/strings.cpp
  ${SRC}/shaman/core/id.cpp
)

target_include_directories(shaman_jni PRIVATE ${SRC} ${SHAMAN_DEPS_INCLUDE})
target_compile_options(shaman_jni PRIVATE -ffunction-sections -fdata-sections -Wall -Wextra)
target_link_options(shaman_jni PRIVATE -Wl,--gc-sections)
target_link_libraries(shaman_jni PRIVATE m dl log)
