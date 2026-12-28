# The writing model's native side: llama.cpp (fetched by scripts/build-llm.sh, MIT) and Kotomo's
# small wrapper. Built by that script into build/llm-prebuilt, not by Gradle: llama.cpp takes long
# to compile and changes rarely.
#   -DLLAMA_SRC=<llama.cpp checkout>   required
#   -DKOTOMO_LLM_CLI=ON                also builds llm_cli, the desktop prompt check
cmake_minimum_required(VERSION 3.22)
project(kotomo_llm C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT LLAMA_SRC)
    message(FATAL_ERROR "set LLAMA_SRC to a llama.cpp checkout (scripts/build-llm.sh does)")
endif()

set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
add_subdirectory(${LLAMA_SRC} llama)

add_library(kotomo_llm_core STATIC kotomo_llm.cpp)
target_link_libraries(kotomo_llm_core PUBLIC llama)
target_include_directories(kotomo_llm_core PUBLIC ${CMAKE_CURRENT_LIST_DIR})

if(ANDROID)
    add_library(kotomo-llm SHARED kotomo_llm_jni.cpp)
    target_link_libraries(kotomo-llm PRIVATE kotomo_llm_core ggml)
    target_link_options(kotomo-llm PRIVATE "-Wl,-z,max-page-size=16384")
endif()

if(KOTOMO_LLM_CLI)
    add_executable(llm_cli llm_cli.cpp)
    target_link_libraries(llm_cli PRIVATE kotomo_llm_core ggml)
endif()
