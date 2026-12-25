# RawLUX

RawLUX was built to capture **50 MP JPEGs with true-to-life colors, natural lighting and less noise** straight out of the camera.

Exposure and color are pre-calibrated for the OPPO Find X9 Ultra. Program Mode, LK-R and 50 MP reconstruction are selected by default. Just open the app and shoot. No config file needed.

[Download RawLUX R2.0 for ARM64](https://github.com/koboltzz/RawLUX/releases/download/R2.0/RawLUX-R2.0-arm64-v8a.apk) · [Release and checksums](https://github.com/koboltzz/RawLUX/releases/tag/R2.0) · [Changelog](CHANGELOG.md) · [Build](BUILD.md) · [Privacy](PRIVACY.md)

RawLUX is a fork of [RawLens 2.4.67](https://github.com/matthew777777/RawLens/releases/tag/2.4.67). Full credit to Matthew and the RawLens contributors for the original camera, [adityawarmanfw](https://github.com/adityawarmanfw/rawr) for RAWR and [eszdman](https://github.com/eszdman/PhotonCamera) for PhotonCamera. The five original device profiles and lens discovery remain available on other phones. Lens access and output sizes depend on hardware and firmware.

## Getting started

Use an ARM64 phone with Android 11 or later, Camera2 RAW and Vulkan 1.1. Install the APK, or unzip the APK package first. Choose the supported lens, hold the phone steady and release the shutter. A fresh Find X9 Ultra installation starts at eight frames. To keep your R1.0 settings, export a JSON backup in R1.0 and import it in R2.0. Both apps can stay installed.

## Cleaner detail and more control over light

- **Auto Highlight** is on by default. In Program Mode, LK-R weighs clipping, persistent bright areas, noise and burst length before using up to one short frame at the start. Six manual EV presets remain available. Hold EV BRACKET for Exposure controls. Separate DNG brackets and sidecars live under Burst.
- **Adaptive Highlights** brings out texture in bright AgX JPEGs, including Ultra HDR. Choose AgX Base or RawLUX Calibrated for the X9 Ultra.
- **NTRL** adds the RAWR 33³ color table and nine controls for exposure, highlights, shadows, midtones, contrast, saturation, vibrance, whites and blacks.
- **Directional chroma denoise** follows edges. From ISO 3200, a 0 EV check compares aligned frames to distinguish color detail from shadow specks. Adaptive RAW protection also checks bright outliers and false color around lights.
- **Edge sharpening** follows contours and fine strokes. Fresh installs start at 15%. Set it to 0% to turn it off. Optional Local noise reduction is under Merge.
- **LK-R alignment** handles larger shifts and invalid samples more robustly. Tile checks reduce color seams in JPEG and DNG. Fast subjects can still show ghosting.

## Faster shooting and a bigger queue

- **Keep shooting** while earlier photos merge. A storage-backed queue replaces the shared eight-photo and 48-input caps. Capacity depends on storage, memory and camera buffers. Fully staged jobs can resume when the app reopens.
- **CRAW Live v2** offers lossless queue compression or Original RAW. Each job keeps its processing settings. Switch RAW Crop, MP or JPEG / JPEG + DNG / DNG between bursts during a merge.
- **Tap again** to shorten a running burst and queue a follow-up. Submitted exposures finish. A white shutter, gold progress ring, glow and adjustable haptics give immediate feedback.
- **Progress** distinguishes requested, received and used frames. The expanded notification shows version, queue and Battery saver status. Cancel pending jobs with a second tap within ten seconds. Saves already in progress finish.
- **Performance** improvements include pipelined capture, native scoring of packed RAW, faster hot-pixel checks, lower JPEG memory use and paced background work. Live metering and histogram updates recover after a burst.

## A clearer viewfinder

- **RAW preview** crops before scaling, uses more sensor detail and offers per-lens resolution choices. Focus peaking, the loupe, tap focus and face boxes line up at 1.5× and 2×. Startup recovery helps with blank previews.
- **Steady viewfinder** adds automatic 3% or 5% margins on supported rear cameras and an optional telephoto shake warning. Hold Grid to choose from 15 guides. Hold RAW Crop to check output sizes.
- **Battery saver** under General uses a lighter preview, fewer merge workers and Original RAW. Your normal choices return when you switch it off.

## Settings, backups and diagnostics

- **Live search** jumps to settings as you type. Rotating menus, clearer disabled controls, consistent ZSL Mode labels and a burst slider with +/− buttons show effective limits and the planned exposures. JPEG and JPEG XL controls are grouped together. LK-R Lab starts hidden.
- **Backup & restore** includes RAW sizes, formats, extended shutter and more photo and video options. First launch offers import guidance and What's new. An example filename ends in `_LK-R_N8_R2_0.jpg`. N8 records the requested count.
- **Debug** can compare preview power and FPS, record lens data and measure the last 100 live LK-R jobs, including frame gaps, selection, queue time and processing stages. Logging is opt-in.
- **Experimental** Gyro-assisted sharpness and Motion deblur are unfinished. Both are off by default under Debug. Steady viewfinder is separate.

## Find X9 Ultra lens profiles

The exposure offsets below are calibrated relative to one another to reduce brightness shifts between the four rear cameras in P mode. The lens buttons apply the matching profile automatically.

| Lens | P mode exposure bias | Optical stabilization request |
| --- | ---: | --- |
| 0.6× ultra-wide | -0.20 EV | Camera default |
| 1× main | -0.55 EV | Off |
| 3× telephoto | -0.55 EV | Off |
| 10× telephoto | -0.20 EV | Off |

The profiles allow P mode to use shutter times up to about 1/15 s for a normal exposure. On the main and telephoto cameras, RawLUX requests that the camera turn off optical image stabilization (OIS). The firmware decides whether to honor that request.

LK-R aligns the RAW frames to compensate for movement **between** exposures. It can still lose detail if the camera or subject moves **during** an exposure. A steady grip and a still subject help at 1/16 s.

## Read the filename and merge report

In `IMG_20261225_133342_527_LK-R_N8_R2_0.jpg`, N8 is the chosen burst size. Mode limits, an early stop or rejected frames can reduce the actual count. Check the last LK-R merge report for received and accepted frames. With Performance diagnostics enabled, use Copy lens measurements in Debug for more detail. Review any data before sharing it.

## Earlier benchmarks

[Six-frame synthetic comparison](docs/six-frame-comparison.md) covers R1.0 and RawLens 2.4.67. R2.0 uses different defaults and processing.

## Source and credits

RawLUX builds on [RawLens by matthew777777](https://github.com/matthew777777/RawLens/tree/eeceb22dd2711987f4add65ef036a5b52c975c85) and its contributors. The RawLUX distribution uses GPL-3.0 with AGPL-3.0 terms for the RapidRAW-derived code. Individual components retain their own licenses. See [LICENSE](LICENSE), [third-party notices](NOTICE.md), [license texts](LICENSES) and [the source map](BUILD.md).

When reporting a problem, include the phone, firmware, lens, mode, burst length and a description of what happened. Check location metadata before sharing photos.
