cmake_minimum_required(VERSION 3.22.1)
project(dexvnc C CXX)

# DexVNC native core: TigerVNC 1.16.2 `common/` (client half only) + libjpeg-turbo
# (NEON) + pixman's region code, linked into libdexvnc.so together with our
# session/presenter/JNI layer. See docs/ARCHITECTURE.md §2/§4.
#
# Third-party sources live in git submodules under third_party/ and are never
# edited (CLAUDE.md rule 7); everything they need is provided from shim/.

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 99)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
set(TP "${REPO_ROOT}/third_party")
set(TIGER "${TP}/tigervnc/common")

if(NOT EXISTS "${TIGER}/rfb/CConnection.cxx")
  message(FATAL_ERROR "Submodules missing: run `git submodule update --init --recursive`")
endif()

# Release-like optimisation even for debug APKs: decoding speed matters while testing.
if(NOT CMAKE_BUILD_TYPE OR CMAKE_BUILD_TYPE STREQUAL "Debug")
  set(DEXVNC_OPT "-O2")
else()
  set(DEXVNC_OPT "")
endif()

# ---------------------------------------------------------------- libjpeg-turbo
# Upstream refuses add_subdirectory(); build it as an external project with the
# same NDK toolchain. Full NEON intrinsics are enabled by default on arm64.
include(ExternalProject)
set(JPEG_PREFIX "${CMAKE_BINARY_DIR}/jpeg-install")
set(JPEG_LIB "${JPEG_PREFIX}/lib/libjpeg.a")
file(MAKE_DIRECTORY "${JPEG_PREFIX}/include")
ExternalProject_Add(jpeg_ext
  SOURCE_DIR "${TP}/libjpeg-turbo"
  BINARY_DIR "${CMAKE_BINARY_DIR}/jpeg-build"
  INSTALL_DIR "${JPEG_PREFIX}"
  CMAKE_ARGS
    -DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}
    -DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}
    -DANDROID_ABI=${ANDROID_ABI}
    -DANDROID_PLATFORM=${ANDROID_PLATFORM}
    -DANDROID_ARM_NEON=TRUE
    -DCMAKE_BUILD_TYPE=Release
    -DCMAKE_INSTALL_PREFIX=<INSTALL_DIR>
    -DCMAKE_INSTALL_LIBDIR=lib
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON
    -DENABLE_SHARED=OFF
    -DENABLE_STATIC=ON
    -DWITH_TURBOJPEG=OFF
    -DWITH_TOOLS=OFF
    -DWITH_TESTS=OFF
    -DREQUIRE_SIMD=ON
  BUILD_BYPRODUCTS "${JPEG_LIB}"
)
add_library(jpeg STATIC IMPORTED GLOBAL)
set_target_properties(jpeg PROPERTIES
  IMPORTED_LOCATION "${JPEG_LIB}"
  INTERFACE_INCLUDE_DIRECTORIES "${JPEG_PREFIX}/include")
add_dependencies(jpeg jpeg_ext)

# ---------------------------------------------------------------- pixman (regions only)
add_library(pixman_region STATIC
  "${TP}/pixman/pixman/pixman-region16.c"
  shim/pixman_glue.c)
target_include_directories(pixman_region PUBLIC "${TP}/pixman/pixman" shim/pixman)
target_compile_definitions(pixman_region PRIVATE HAVE_CONFIG_H)
target_compile_options(pixman_region PRIVATE -O2 -w)

# ---------------------------------------------------------------- TigerVNC common (client)
set(TIGER_SRC
  core/Configuration.cxx core/Exception.cxx core/Logger.cxx core/Logger_file.cxx
  core/Logger_stdio.cxx core/LogWriter.cxx core/Region.cxx core/Timer.cxx
  core/string.cxx core/time.cxx core/xdgdirs.cxx
  rdr/BufferedInStream.cxx rdr/BufferedOutStream.cxx rdr/FdInStream.cxx
  rdr/FdOutStream.cxx rdr/HexInStream.cxx rdr/HexOutStream.cxx rdr/RandomStream.cxx
  rdr/ZlibInStream.cxx rdr/ZlibOutStream.cxx
  network/Socket.cxx network/TcpSocket.cxx network/UnixSocket.cxx
  rfb/CConnection.cxx rfb/CMsgReader.cxx rfb/CMsgWriter.cxx rfb/CSecurityPlain.cxx
  rfb/CSecurityStack.cxx rfb/CSecurityVeNCrypt.cxx rfb/CSecurityVncAuth.cxx
  rfb/ClientParams.cxx rfb/CopyRectDecoder.cxx rfb/Cursor.cxx rfb/DecodeManager.cxx
  rfb/Decoder.cxx rfb/d3des.c rfb/HextileDecoder.cxx rfb/JpegDecompressor.cxx
  rfb/JPEGDecoder.cxx rfb/KeysymStr.c rfb/PixelBuffer.cxx rfb/PixelFormat.cxx
  rfb/RREDecoder.cxx rfb/RawDecoder.cxx rfb/Security.cxx rfb/SecurityClient.cxx
  rfb/ServerParams.cxx rfb/TightDecoder.cxx rfb/ZRLEDecoder.cxx rfb/encodings.cxx
  rfb/obfuscate.cxx)
list(TRANSFORM TIGER_SRC PREPEND "${TIGER}/")
add_library(tigervnc STATIC ${TIGER_SRC})
target_include_directories(tigervnc PUBLIC "${TIGER}" shim/tigervnc)
target_compile_definitions(tigervnc PUBLIC HAVE_CONFIG_H)
# Upstream keeps assertions on in every build type; so do we.
target_compile_options(tigervnc PRIVATE -UNDEBUG ${DEXVNC_OPT} -Wno-unused-parameter -Wno-deprecated-declarations)
target_link_libraries(tigervnc PUBLIC pixman_region jpeg z)

# ---------------------------------------------------------------- libdexvnc.so
add_library(dexvnc SHARED
  dexvnc/AndroidLogger.cpp
  dexvnc/CConn.cpp
  dexvnc/Framebuffer.cpp
  dexvnc/Jni.cpp
  dexvnc/Presenter.cpp
  dexvnc/Session.cpp)
target_compile_options(dexvnc PRIVATE ${DEXVNC_OPT} -Wall -Wextra -Wno-unused-parameter -Wno-missing-field-initializers)
target_link_libraries(dexvnc PRIVATE tigervnc android log)
# Keep only the JNI entry points exported; smaller, faster to load.
target_link_options(dexvnc PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
