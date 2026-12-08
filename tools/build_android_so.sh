#!/bin/sh
# Build libmain.so + libSDL3.so for arm64-v8a with the NDK and drop them into jniLibs.
#   tools/build_android_so.sh [ninja-target...]          (AOT mode; needs gen/)
#   W64_LAZY_JIT=1 tools/build_android_so.sh             (Clean-Room Lazy JIT mode; ZERO gen/)
# env: ANDROID_SDK (default /sdk), W64_LAZY_JIT (0|1), GUEST_OPT (default "-O2;-march=armv8.2-a"), JOBS (default 14)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK=${ANDROID_SDK:-/sdk}
[ -f $ROOT/build/mono-android/mono/mini/.libs/libmini-static.a ] || sh $ROOT/tools/build_mono_android.sh
NDK=${ANDROID_NDK:-$SDK/ndk/27.3.13750724}
[ -d "$NDK" ] || NDK=$(ls -d "$SDK"/ndk/27.* "$SDK"/ndk/* 2>/dev/null | head -n1)
CMAKE=$SDK/cmake/3.31.6/bin/cmake
[ -x "$CMAKE" ] || CMAKE=$(command -v cmake)
NINJA=$SDK/cmake/3.31.6/bin/ninja
[ -x "$NINJA" ] || NINJA=$(command -v ninja)
if [ "${W64_LAZY_JIT:-0}" = "1" ]; then
  BD=$ROOT/build/android-lazy
  EXTRA_CMAKE="-DW64_LAZY_JIT=ON"
else
  BD=$ROOT/build/android
  EXTRA_CMAKE="-DW64_LAZY_JIT=OFF"
  python3 $ROOT/tools/gen_modules.py $ROOT/ref/lift/layout.json $ROOT/gen/modules_table.c
fi
mkdir -p $BD
$CMAKE -S $ROOT/android/native -B $BD -G Ninja -DCMAKE_MAKE_PROGRAM=$NINJA \
  -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 \
  -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release $EXTRA_CMAKE "-DGUEST_OPT=${GUEST_OPT:--O2;-march=armv8.2-a}" > $BD.cmake.log 2>&1 || { tail -30 $BD.cmake.log; exit 1; }
if [ $# -gt 0 ]; then $NINJA -C $BD -j${JOBS:-14} "$@"; exit $?; fi
$NINJA -C $BD -j${JOBS:-14} main hp_dxvk_192 hp_dxvk_269
J=$ROOT/android/app/src/main/jniLibs/arm64-v8a
mkdir -p $J
S=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip
if [ "${W64_LAZY_JIT:-0}" = "1" ]; then
  $S --strip-unneeded -o $J/libmain.so $BD/libmain.so
else
  $S --strip-debug -o $J/libmain.so $BD/libmain.so
fi
$S --strip-unneeded -o $J/libSDL3.so $(find $BD -name libSDL3.so | head -1)
for B in libhp_dxvk_192.so libhp_dxvk_269.so; do
  BP=$(find $BD -name "$B" | head -1)
  [ -n "$BP" ] && $S --strip-unneeded -o "$J/$B" "$BP"
done
for H in libhook_impl.so libmain_hook.so libfile_redirect_hook.so libgsl_alloc_hook.so; do
  HP=$(find $BD -name "$H" | head -1)
  [ -n "$HP" ] && $S --strip-unneeded -o "$J/$H" "$HP"
done
ls -lh $J
