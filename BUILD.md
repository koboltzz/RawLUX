# Building RawLUX R2.0

This release is based on [RawLens 2.4.67 at eeceb22](https://github.com/matthew777777/RawLens/tree/eeceb22dd2711987f4add65ef036a5b52c975c85). Use the project root for all commands. The Android package is `app.rawlux.r2_0`, version name `R2.0` and version code `20000`. The original `com.matthew.rawlens` namespace keeps the existing JNI bindings.

## Build and test

Install a JDK 21, Android SDK Platform 37 and Android Build Tools 37.0.0. Set `JAVA_HOME` and `ANDROID_HOME`. The wrapper selects Gradle 9.8.2. The Android Gradle plugin is pinned to 9.4.1. The first build needs access to the dependency repositories.

```sh
./gradlew :app:assembleGithubRelease :app:testGithubReleaseUnitTest
```

The unsigned APK appears in `app/build/outputs/apk/github/release/`. The JVM test report is in `app/build/reports/tests/testGithubReleaseUnitTest/index.html`. The manifest targets API 35 and declares API 29 as the minimum. The welcome screen requires Android 11 (API 30) or newer. Only ARM64 is packaged.

## Native modules

Gradle packages the libraries in [app/lib/arm64-v8a](app/lib/arm64-v8a). The base libraries come from the [upstream ARM64 release](https://github.com/matthew777777/RawLens/releases/tag/2.4.67). The original ARM64 APK has SHA-256 `4cc4b188137cab0c6688365a678d4c94f458f1d505f05d4856631add377c9bfe`.

The following scripts rebuild the RawLUX residual and JPEG filters, motion analysis, preview and peaking modules and LK-R pipeline on x86-64 Linux. Install Android NDK r27d, CMake and Ninja. Run them before the Gradle build. The optional Python command regenerates the packed NTRL table from the included RAWR source.

```sh
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.3.13750724"
python3 validation/R1.1-B27/make_lut.py
sh app/native/compile.sh
sh app/native/build-motion.sh
sh app/native/build-preview.sh
sh app/native/build-peaking.sh
sh app/native/build-lkr.sh
```

## Sign a personal build

Use your own private keystore outside this checkout. Add the Android Build Tools directory to `PATH` and set `KEYSTORE` to the keystore path. Enter the password when prompted.

```sh
export PATH="$ANDROID_HOME/build-tools/37.0.0:$PATH"
zipalign -P 16 -f 4 app/build/outputs/apk/github/release/app-github-release-unsigned.apk aligned.apk
apksigner sign --ks "$KEYSTORE" --out RawLUX-local.apk aligned.apk
apksigner verify --verbose --print-certs RawLUX-local.apk
zipalign -c -P 16 4 RawLUX-local.apk
```

Android updates of an installed package require a compatible signing identity. For parallel development, choose a distinct application ID. Keep signing keys private.

## Source map

| Location | Contents |
| --- | --- |
| [app/java](app/java) and [app/res](app/res) | Camera, viewfinder, settings, capture queue and image output |
| [app/src/test](app/src/test) | JVM tests for capture behavior, settings and processing |
| [app/assets](app/assets) | Models, shaders, license notices and the Find X9 Ultra preset |
| [app/native](app/native) | Residual and JPEG processing code and build scripts |
| [tools/sr-pipeline](tools/sr-pipeline) | Android super-resolution pipeline bindings |
| [upstream/tools/lkr-lite](upstream/tools/lkr-lite) | LK-R native sources with RawLUX changes |
| [upstream](upstream) | RawLens native sources, build inputs, tools and vendored third-party code, including libjxl |

The unforked source tree and its original build layout are available at the pinned RawLens commit above. The upstream release checklist in [upstream/docs](upstream/docs/release-source.md) describes the original project. This distribution includes the vendored sources directly. The root build uses the source sets in [app/build.gradle](app/build.gradle).

See [NOTICE.md](NOTICE.md) for attribution and [LICENSES](LICENSES) for license texts. RawLUX Kotlin and C additions use GPL-3.0-or-later. Modifications to the Apache-licensed LK-R module follow that module's terms. Carry the corresponding source and notices with any binary release.

## Device checks

Confirm lens discovery and RAW sizes on the target firmware. Take an eight-frame burst in Program Mode, inspect the last merge report and switch to the gallery during a queued job. Check that the output and progress agree. JVM tests cannot establish camera timing, thermals, image quality or background behavior on a specific phone.
