cmake_minimum_required(VERSION 3.22.1)
project(liltorch_jni LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

option(LILTORCH_HAS_LLAMA_SRC "Link against llama.cpp source tree at cpp/llama.cpp" OFF)

find_library(LOG_LIB log)
find_library(ANDROID_LIB android)

add_library(liltorch_jni SHARED liltorch_jni.cpp)

if(LILTORCH_HAS_LLAMA_SRC AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/CMakeLists.txt")
    message(STATUS "LilTorch: Building in-process JNI bridge against llama.cpp source tree")
    set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    add_subdirectory(llama.cpp llama_build)

    target_compile_definitions(liltorch_jni PRIVATE LILTORCH_WITH_LLAMA=1)
    target_include_directories(liltorch_jni PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/include"
        "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/ggml/include"
    )
    target_link_libraries(liltorch_jni PRIVATE llama ggml ${LOG_LIB} ${ANDROID_LIB})
else()
    message(STATUS "LilTorch: Building stub JNI library (runtime uses packaged llama-server b13630)")
    target_link_libraries(liltorch_jni PRIVATE ${LOG_LIB} ${ANDROID_LIB})
endif()

# Enforce 16 KB page alignment required for modern Android 15/16 devices
target_link_options(liltorch_jni PRIVATE "-Wl,-z,max-page-size=16384")
