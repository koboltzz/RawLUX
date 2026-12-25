#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK r27 directory}"
cc="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
"$cc" -std=c11 -O3 -shared -fPIC -ffp-contract=off -fvisibility=hidden -fstack-protector-strong \
    -Wall -Wextra -Werror -Wl,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384,--no-undefined,-soname,libx9uresidual.so \
    -o ../lib/arm64-v8a/libx9uresidual.so x9u.c lucid.c lux_local.c -lm -ljnigraphics
