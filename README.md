# RawLUX

**An Android RAW camera with handheld exposure bracketing, background merging and AgX color.** RawLUX is an independent fork of [RawLens 2.4.67](https://github.com/matthew777777/RawLens/releases/tag/2.4.67). The first public version is **R1.0**.

[Download the ARM64 APK](https://github.com/koboltzz/RawLUX/releases/download/R1.0/RawLUX-R1.0-arm64-v8a.apk) · [Release and checksums](https://github.com/koboltzz/RawLUX/releases/tag/R1.0) · [Changelog](CHANGELOG.md) · [Build from source](BUILD.md) · [Privacy](PRIVACY.md)

## Take your first photo

Use an ARM64 phone with Android 11 or later, Camera2 RAW access and Vulkan 1.1. Install the APK, allow camera access and choose a lens. Available lenses and RAW sizes depend on the phone and firmware. RawLUX R1.0 uses `app.rawlux.r1_0` and can coexist with RawLens. Settings are separate. Both apps can save to `DCIM/RawLens`.

1. Start in **P**. A press of the shutter captures six frames with LK-R and Balanced bracketing.
2. Tap the **MP button** to change the output size. At 1×, a 4096 × 3072 RAW stream can produce a 12.6 MP image or an 8192 × 6144 reconstruction. Both use the same sensor stream. The detail recovered at 50 MP depends on focus, light and movement between frames.
3. Open **Merge**. Hold the wide **LK-R** tile to change the burst length. Tap the adjacent **EV** tile to cycle presets, or hold it for help.
4. Once the frames have been captured, take another shot while the first one processes. Allow notifications to follow progress in the background.

## Bright windows and moving subjects

The EV tile sets the exposure sequence for LK-R. The separate HDR+ tile selects a different merge engine. These examples show a six-frame burst in P.

| Preset | Requested exposures | When to use it |
| --- | --- | --- |
| Balanced | One +2 EV, one -2 EV, four normal | Start here for everyday scenes. |
| Strong | One +2 EV, one -3 EV, four normal | Try this for a bright window in a darker room. |
| Highlights only | One -3 EV, five normal | Skip the long exposure when the camera or subject is moving. |
| Maximum | One -3 EV, one -6 EV, an optional +1.5 EV and the rest normal | For intense light sources. Very short exposures may show noise or flicker. |
| Off | Six normal | Keep LK-R active at one exposure. |

**Auto Highlights only** in **Settings → Merge** is optional and starts off. At ISO 1600 or higher, eligible bracketed shots switch to Highlights only for that capture. The choice appears briefly above the shutter. The saved preset stays in place. The separate Auto preset uses the zero-shutter-lag buffer to decide whether to bracket.

A +2 EV frame can take four times as long as a normal frame. At 1/60 s this works out to about 1/15 s. For fast action, try **S** with **Less ghosting in S mode**. This caps the burst at three frames and can leave more noise.

## Check what went into a photo

**Settings → Burst** shows the effective frame count, planned exposures and queue capacity. Live LK-R uses up to 30 inputs for 2× reconstruction or SR zoom, and up to 59 at sensor size at 1×. Camera limits and frame rejection may reduce the count.

A name ending in `_LK-R_R1_0_B12.jpg` records a burst setting of 12 at shutter press. Look under **Merge → RawLUX · Last LK-R merge** for the received and used frames, exposure order, sensor timestamps and processing times.

With source burst saving off, the queue can hold up to eight six-frame shots or two 24-frame shots. Free space, temperature, memory and Android background limits can reduce capacity. Progress is an estimate. Closing the process can lose pending jobs.

## Adjust the JPEG

**JPEG options** groups compression, chroma sampling, noise reduction and sharpening. The defaults are 99% quality, 4:4:4 and 100% ISO-dependent chroma denoise. Additional luma denoise and masked edge sharpening start at zero. Edge color cleanup is optional. These controls affect the JPEG base image before encoding. DNG, JPEG XL and the Ultra HDR gain map bypass this finishing step.

The AgX preset uses 150% contrast and a 75% highlight shoulder. Try **Photo → Advanced tone & color** to tune it. **Exposure & metering → Program AE by lens** lets you configure individual lenses. RawLUX includes an OPPO Find X9 Ultra preset and retains the original device profiles.

## Source and credits

RawLUX builds on [RawLens by matthew777777](https://github.com/matthew777777/RawLens/tree/eeceb22dd2711987f4add65ef036a5b52c975c85) and its contributors. The RawLUX distribution uses GPL-3.0 with AGPL-3.0 terms for the RapidRAW-derived code. Individual components retain their own licenses. See [LICENSE](LICENSE), [third-party notices](NOTICE.md), [license texts](LICENSES) and [the source map](BUILD.md).

When reporting a problem, include the phone, firmware, lens, mode, burst length and a description of what happened. Check location metadata before sharing photos.
