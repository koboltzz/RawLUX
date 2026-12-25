#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
set -eu
cd "$(dirname "$0")"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK r27 directory}"
cc="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang++"
"$cc" -std=c++17 -O3 -fno-fast-math -ffp-contract=off -fPIC -shared -fno-rtti -fno-exceptions -nostdlib++ \
  -fvisibility=hidden -fstack-protector-strong -Wl,-s,--exclude-libs,ALL,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384,--no-undefined,-soname,librawLuxPreview.so \
  lux-preview.cpp \
  -o ../lib/arm64-v8a/librawLuxPreview.so
