# libmain.so: Win64 runtime + (AOT lifted modules OR Clean-Room Cranelift Lazy JIT) +
# native Unity Mono 4.8 + Direct3D 11 bridge + DXVK, and libSDL3.so, for arm64-v8a.
# Built with tools/build_android_so.sh (or W64_LAZY_JIT=1 tools/build_android_so.sh).
cmake_minimum_required(VERSION 3.22)
project(tfrecomp C CXX ASM)
set(ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../..)
option(W64_LAZY_JIT "Clean-room on-device Cranelift ARM64 JIT (zero generated game code)" OFF)
set(GEN_DIR "${ROOT}/gen" CACHE PATH "generated code: <GEN_DIR>/<Module>/recomp_*.c")
set(GUEST_OPT "-O2;-march=armv8.2-a" CACHE STRING "optimisation for generated code")
set(DXVK_SOURCE "${ROOT}/build/dxvk-src" CACHE PATH "DXVK 1.9.2 prepared by gfx/dxvk/prepare.py + shaders.py")
set(DXVK_269_SOURCE "${ROOT}/build/dxvk-269" CACHE PATH "DXVK 2.6.9 GPLALL prepared by gfx/dxvk/prepare_269.py")
set(MONO_BUILD "${ROOT}/build/mono-android" CACHE PATH "Cross-compiled ARM64 Mono build dir")
set(TF_JIT_LIB "${ROOT}/jit/target/aarch64-linux-android/release/libtfjit.a" CACHE FILEPATH "Clean-room Cranelift ARM64 JIT staticlib")

# SDL3 (shared: SDLActivity loads libSDL3.so itself)
set(SDL_SHARED ON CACHE BOOL "" FORCE)
set(SDL_STATIC OFF CACHE BOOL "" FORCE)
set(SDL_TEST_LIBRARY OFF CACHE BOOL "" FORCE)
set(SDL_TESTS OFF CACHE BOOL "" FORCE)
set(SDL_EXAMPLES OFF CACHE BOOL "" FORCE)
add_subdirectory(${ROOT}/third_party/SDL3-3.2.12 sdl3)

# Adreno custom Vulkan driver loader + namespace bypass hooks (libadrenotools)
add_subdirectory(${ROOT}/third_party/libadrenotools adrenotools)
foreach(HOOK_TGT hook_impl main_hook file_redirect_hook gsl_alloc_hook)
  if(TARGET ${HOOK_TGT})
    target_link_options(${HOOK_TGT} PRIVATE "-Wl,-z,max-page-size=16384")
  endif()
endforeach()

# Switchable DXVK shared backend plugins: libhp_dxvk_192.so + libhp_dxvk_269.so
add_subdirectory(${ROOT}/gfx/dxvk dxvk_192)
if(EXISTS "${DXVK_269_SOURCE}/PREPARE_269_SHA256")
  add_subdirectory(${ROOT}/gfx/dxvk_269 dxvk_269)
endif()

set(GUEST_OBJS)
set(EXTRA_MAIN_SRCS)
if(W64_LAZY_JIT)
  message(STATUS "Building CLEAN-ROOM LAZY JIT libmain.so (zero gen/ lifted game code)")
  if(NOT EXISTS "${TF_JIT_LIB}")
    message(FATAL_ERROR "Missing ${TF_JIT_LIB}; build jit/ with cargo build --release --target aarch64-linux-android")
  endif()
else()
  # lifted modules: each with its own dispatch/import table names (tools/build_host.sh does the same)
  set(MODULES TheForest fmod fmodstudio CSteamworks UnityImageNativePlugin)
  file(STRINGS ${ROOT}/config/o0_host.txt O0_UNITS REGEX "^[A-Za-z]")
  foreach(M ${MODULES})
    file(GLOB SRC CONFIGURE_DEPENDS ${GEN_DIR}/${M}/recomp_*.c)
    add_library(g_${M} OBJECT ${SRC})
    target_include_directories(g_${M} PRIVATE ${ROOT}/runtime/include ${GEN_DIR}/${M})
    target_compile_definitions(g_${M} PRIVATE recomp_dispatch_table=${M}_dispatch_table
        recomp_dispatch_count=${M}_dispatch_count recomp_imports=${M}_imports)
    target_compile_options(g_${M} PRIVATE ${GUEST_OPT} -w -fwrapv -fno-strict-aliasing -ffp-contract=off -g0
        -fvisibility=hidden -fno-unwind-tables -fno-asynchronous-unwind-tables)
    set_property(TARGET g_${M} PROPERTY POSITION_INDEPENDENT_CODE ON)
    list(APPEND GUEST_OBJS $<TARGET_OBJECTS:g_${M}>)
  endforeach()
  # bisect: compile listed units at -O1 (avoids -O2 hoisting/aliasing bugs in NGUI/Unity
  # while keeping c_shadow register-allocated instead of spilling every instruction at -O0)
  foreach(u ${O0_UNITS})
    string(STRIP "${u}" u)
    set_source_files_properties(${GEN_DIR}/${u}.c PROPERTIES COMPILE_OPTIONS "-O1")
  endforeach()
  # Promote top profiled hot lifted units to -O3 + ARMv8.2 dotprod/fp16 (auto-vectorization + loop unrolling)
  set(HOT_O3_UNITS
      TheForest/recomp_funcs_0010 TheForest/recomp_funcs_0017 TheForest/recomp_funcs_0025
      TheForest/recomp_funcs_0028 TheForest/recomp_funcs_0036 TheForest/recomp_funcs_0040
      TheForest/recomp_funcs_0052 TheForest/recomp_funcs_0057 TheForest/recomp_funcs_0074
      TheForest/recomp_funcs_0076 fmod/recomp_funcs_0000 fmod/recomp_funcs_0001 fmod/recomp_funcs_0002)
  foreach(u ${HOT_O3_UNITS})
    if(EXISTS "${GEN_DIR}/${u}.c")
      set_source_files_properties(${GEN_DIR}/${u}.c PROPERTIES COMPILE_OPTIONS "-O3;-march=armv8.2-a+dotprod+fp16")
    endif()
  endforeach()
  list(APPEND EXTRA_MAIN_SRCS ${GEN_DIR}/modules_table.c)
endif()

file(GLOB RT_SOURCES CONFIGURE_DEPENDS ${ROOT}/runtime/src/*.c)
add_library(main SHARED ${CMAKE_CURRENT_SOURCE_DIR}/android_main.c ${ROOT}/gfx/dxvk/hp_vulkan_driver.cpp
    ${RT_SOURCES} ${ROOT}/runtime/src/mono_tramp.S
    ${ROOT}/runtime/include/eh64.c ${EXTRA_MAIN_SRCS} ${GUEST_OBJS})
target_include_directories(main PRIVATE
    ${ROOT}/runtime/include ${ROOT}/runtime/src ${ROOT}/gfx
    ${ROOT}/third_party/mono ${MONO_BUILD}
    ${ROOT}/third_party/mono/eglib/src ${MONO_BUILD}/eglib/src)
if(W64_LAZY_JIT)
  target_compile_definitions(main PRIVATE W64_LAZY_JIT=1)
endif()
# -fsigned-char: plain char is unsigned on arm64 but signed on the x86 host the runtime is developed on.
target_compile_options(main PRIVATE $<$<COMPILE_LANGUAGE:C>:-O3 -march=armv8.2-a+dotprod+fp16 -flto=thin -g -fwrapv -fno-strict-aliasing -ffp-contract=off -fsigned-char -fvisibility=hidden -Wno-unused-function>
    $<$<COMPILE_LANGUAGE:CXX>:-O3 -march=armv8.2-a+dotprod+fp16 -flto=thin -std=c++17 -fvisibility=hidden -w>)
target_link_libraries(main PRIVATE
    SDL3::SDL3-shared
    -Wl,--start-group
    ${MONO_BUILD}/mono/mini/.libs/libmini-static.a
    ${MONO_BUILD}/mono/metadata/.libs/libmonoruntime-static.a
    ${MONO_BUILD}/mono/metadata/.libs/libmonoruntime-config.a
    ${MONO_BUILD}/libgc/.libs/libmonogc-static.a
    ${MONO_BUILD}/mono/io-layer/.libs/libwapi.a
    ${MONO_BUILD}/mono/utils/.libs/libmonoutils.a
    ${MONO_BUILD}/eglib/src/.libs/libeglib.a
    -Wl,--end-group
    adrenotools log android dl m)
if(W64_LAZY_JIT)
  target_link_libraries(main PRIVATE "${TF_JIT_LIB}")
endif()
target_link_options(main PRIVATE "-flto=thin" "-Wl,-z,max-page-size=16384")
set_target_properties(main PROPERTIES LINKER_LANGUAGE CXX)
