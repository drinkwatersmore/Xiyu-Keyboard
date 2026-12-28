# [INPUT]: Mitsu 0.7 源码和排序补丁。
# [POS]: 仅在构建目录应用补丁。
# [PROTOCOL]: Update this header on change, then check AGENTS.md
# [OUTPUT]: 构建 libkotomo_context.so：用光标前后的文字给同音词打分（doc/en-us/engine-contract.md）。
# Mitsu 的源码原样放在 third_party/mitsu，只编译 engine.cpp。它的输入会话和 JNI 不进安装包。
cmake_minimum_required(VERSION 3.22.1)
project(kotomo_context CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(MITSU_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../third_party/mitsu")

# 只修改构建目录内的副本。配置时检查补丁是否仍适用。
find_package(Git REQUIRED)
set(MITSU_PATCH "${CMAKE_CURRENT_SOURCE_DIR}/../../patches/mitsu/0001-ranking-only.patch")
# 隔离旧构建目录，避免 0.6 的 adaptive.hpp 遮蔽新版头文件。
set(MITSU_BUILD "${CMAKE_CURRENT_BINARY_DIR}/mitsu070")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${MITSU_PATCH}")
configure_file("${MITSU_ROOT}/src/engine.cpp" "${MITSU_BUILD}/engine.cpp" COPYONLY)
configure_file("${MITSU_ROOT}/include/mitsu.hpp" "${MITSU_BUILD}/mitsu.hpp" COPYONLY)
execute_process(COMMAND "${GIT_EXECUTABLE}" apply --no-index "${MITSU_PATCH}"
                WORKING_DIRECTORY "${MITSU_BUILD}" COMMAND_ERROR_IS_FATAL ANY)

add_library(kotomo_context SHARED
  context_order.cc
  jni/context_jni.cc
  "${MITSU_BUILD}/engine.cpp")
target_include_directories(kotomo_context PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}" "${MITSU_BUILD}" "${MITSU_ROOT}/src")
target_compile_options(kotomo_context PRIVATE -Wall -Wextra -O2
  -fvisibility=hidden -fvisibility-inlines-hidden -ffunction-sections -fdata-sections)
target_link_options(kotomo_context PRIVATE
  "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/jni/exports.map"
  "-Wl,--exclude-libs,ALL"
  "-Wl,--gc-sections"
  "-Wl,-z,max-page-size=16384")
set_target_properties(kotomo_context PROPERTIES LINK_DEPENDS
                      "${CMAKE_CURRENT_SOURCE_DIR}/jni/exports.map")
