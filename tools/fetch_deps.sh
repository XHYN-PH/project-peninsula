#!/bin/sh
# Fetch the pinned third-party sources used by the build into third_party/ (never committed):
#   - pcrecomp (MIT, x86-64 -> C lifter) at efa71c9 + tools/patches/pcrecomp-theforest.patch
#   - dxvk-native (zlib, Direct3D 11 -> Vulkan) at tag native-1.9.2b
#   - Unity-Technologies/mono (MIT/LGPL, unity-5.6-mbe Boehm GC) at 1a11b91 + tools/patches/mono-unity56-android.patch
#   - SDL 3.2.12 (zlib, Android window/input/gamepad/audio)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TP=$ROOT/third_party

PCRECOMP_REPO=https://github.com/sp00nznet/pcrecomp.git
PCRECOMP_COMMIT=d949cb87666a4384732d9509524cba0880b4d389
DXVK_REPO=https://github.com/Joshua-Ashton/dxvk-native.git
DXVK_TAG=native-1.9.2b
DXVK269_REPO=https://github.com/Digger1955/dxvk-gplall.git
DXVK269_TAG=v2.6.9
MONO_REPO=https://github.com/Unity-Technologies/mono.git
MONO_COMMIT=1a11b91fe95a72b1d5e169b1c2596489ca8c8b34
ADRENOTOOLS_REPO=https://github.com/bylaws/libadrenotools.git
ADRENOTOOLS_COMMIT=8fae8ce254dfc1344527e05301e43f37dea2df80

mkdir -p "$TP/dl"
cd "$TP"
get() { [ -s "$2" ] || curl -fsSL -o "$2" "$1"; }

if [ ! -d pcrecomp/.git ]; then
  git clone -q "$PCRECOMP_REPO" pcrecomp
  (cd pcrecomp && git checkout -q "$PCRECOMP_COMMIT" && git apply "$ROOT/tools/patches/pcrecomp-theforest.patch")
  echo "pcrecomp $PCRECOMP_COMMIT + theforest patch"
fi

if [ ! -d dxvk-native/.git ]; then
  git clone -q --depth 1 --branch "$DXVK_TAG" "$DXVK_REPO" dxvk-native
  echo "dxvk-native $DXVK_TAG"
fi

if [ ! -e dxvk-gplall/src/d3d11/d3d11_device.cpp ]; then
  git clone -q --depth 1 --branch "$DXVK269_TAG" --recurse-submodules "$DXVK269_REPO" dxvk-gplall
  echo "dxvk-gplall $DXVK269_TAG"
fi

if [ ! -d mono/.git ]; then
  git clone -q "$MONO_REPO" mono
  (cd mono && git checkout -q "$MONO_COMMIT" && git apply "$ROOT/tools/patches/mono-unity56-android.patch")
  echo "Unity-Technologies/mono $MONO_COMMIT + unity56-android patch"
fi

[ -d SDL3-3.2.12 ] || {
  get https://github.com/libsdl-org/SDL/releases/download/release-3.2.12/SDL3-3.2.12.tar.gz dl/SDL3-3.2.12.tar.gz
  tar xzf dl/SDL3-3.2.12.tar.gz
}

if [ ! -d libadrenotools/CMakeLists.txt ]; then
  rm -rf libadrenotools
  git clone -q --recursive "$ADRENOTOOLS_REPO" libadrenotools
  (cd libadrenotools && git checkout -q "$ADRENOTOOLS_COMMIT" && git submodule update --init --recursive)
  echo "libadrenotools $ADRENOTOOLS_COMMIT"
fi

echo "third_party ready"
