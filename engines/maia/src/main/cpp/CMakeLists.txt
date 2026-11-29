# The Maia-3 network as a JNI library: built by the NDK for the app, and with the host's
# compiler for the JVM tests (see the buildMaiaHost task in ../../../build.gradle.kts).
cmake_minimum_required(VERSION 3.22)
project(maia CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

add_library(maia SHARED maia_net.cpp maia_jni.cpp)
target_compile_options(maia PRIVATE -O3 -fvisibility=hidden -Wall -Wextra)

if(ANDROID)
    target_link_libraries(maia PRIVATE log)
    # 16 KB pages, required on newer Android devices.
    target_link_options(maia PRIVATE -Wl,-z,max-page-size=16384)
else()
    find_package(JNI REQUIRED)
    target_include_directories(maia PRIVATE ${JNI_INCLUDE_DIRS})
    find_package(Threads REQUIRED)
    target_link_libraries(maia PRIVATE Threads::Threads)
endif()
