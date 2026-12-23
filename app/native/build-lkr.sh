#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
set -eu
cd "$(dirname "$0")/../.."
: "${ANDROID_NDK_HOME:?Point ANDROID_NDK_HOME to the Android NDK r27 directory}"
cmake -S upstream/tools/lkr-lite/src/main/cpp -B .x9u-arm64 -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release \
    -DX9U_SRP="$PWD/app/lib/arm64-v8a/libsrpipeline.so" -DCMAKE_CXX_FLAGS="-ffile-prefix-map=$PWD=."
cmake --build .x9u-arm64 --target lkrpipeline -j4
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded -o .x9u-arm64/liblkr-stripped.so .x9u-arm64/liblkrpipeline.so
cp .x9u-arm64/liblkr-stripped.so app/lib/arm64-v8a/liblkrpipeline.so
