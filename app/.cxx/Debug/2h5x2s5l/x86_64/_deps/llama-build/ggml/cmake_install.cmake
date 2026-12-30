# Install script for directory: /app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml

# Set the install prefix
if(NOT DEFINED CMAKE_INSTALL_PREFIX)
  set(CMAKE_INSTALL_PREFIX "/usr/local")
endif()
string(REGEX REPLACE "/$" "" CMAKE_INSTALL_PREFIX "${CMAKE_INSTALL_PREFIX}")

# Set the install configuration name.
if(NOT DEFINED CMAKE_INSTALL_CONFIG_NAME)
  if(BUILD_TYPE)
    string(REGEX REPLACE "^[^A-Za-z0-9_]+" ""
           CMAKE_INSTALL_CONFIG_NAME "${BUILD_TYPE}")
  else()
    set(CMAKE_INSTALL_CONFIG_NAME "Debug")
  endif()
  message(STATUS "Install configuration: \"${CMAKE_INSTALL_CONFIG_NAME}\"")
endif()

# Set the component getting installed.
if(NOT CMAKE_INSTALL_COMPONENT)
  if(COMPONENT)
    message(STATUS "Install component: \"${COMPONENT}\"")
    set(CMAKE_INSTALL_COMPONENT "${COMPONENT}")
  else()
    set(CMAKE_INSTALL_COMPONENT)
  endif()
endif()

# Install shared libraries without execute permission?
if(NOT DEFINED CMAKE_INSTALL_SO_NO_EXE)
  set(CMAKE_INSTALL_SO_NO_EXE "1")
endif()

# Is this installation the result of a crosscompile?
if(NOT DEFINED CMAKE_CROSSCOMPILING)
  set(CMAKE_CROSSCOMPILING "TRUE")
endif()

# Set default install directory permissions.
if(NOT DEFINED CMAKE_OBJDUMP)
  set(CMAKE_OBJDUMP "/opt/android/sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-objdump")
endif()

if(NOT CMAKE_INSTALL_LOCAL_ONLY)
  # Include the install script for the subdirectory.
  include("/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-build/ggml/src/cmake_install.cmake")
endif()

if("x${CMAKE_INSTALL_COMPONENT}x" STREQUAL "xUnspecifiedx" OR NOT CMAKE_INSTALL_COMPONENT)
  file(INSTALL DESTINATION "${CMAKE_INSTALL_PREFIX}/lib" TYPE STATIC_LIBRARY FILES "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-build/ggml/src/libggml.a")
endif()

if("x${CMAKE_INSTALL_COMPONENT}x" STREQUAL "xUnspecifiedx" OR NOT CMAKE_INSTALL_COMPONENT)
  file(INSTALL DESTINATION "${CMAKE_INSTALL_PREFIX}/include" TYPE FILE FILES
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-cpu.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-alloc.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-backend.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-blas.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-cann.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-cpp.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-cuda.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-kompute.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-opt.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-metal.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-rpc.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-sycl.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/ggml-vulkan.h"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-src/ggml/include/gguf.h"
    )
endif()

if("x${CMAKE_INSTALL_COMPONENT}x" STREQUAL "xUnspecifiedx" OR NOT CMAKE_INSTALL_COMPONENT)
  file(INSTALL DESTINATION "${CMAKE_INSTALL_PREFIX}/lib" TYPE STATIC_LIBRARY FILES "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-build/ggml/src/libggml-base.a")
endif()

if("x${CMAKE_INSTALL_COMPONENT}x" STREQUAL "xUnspecifiedx" OR NOT CMAKE_INSTALL_COMPONENT)
  file(INSTALL DESTINATION "${CMAKE_INSTALL_PREFIX}/lib/cmake/ggml" TYPE FILE FILES
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-build/ggml/ggml-config.cmake"
    "/app/applet/app/.cxx/Debug/2h5x2s5l/x86_64/_deps/llama-build/ggml/ggml-version.cmake"
    )
endif()

