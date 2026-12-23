# RawLUX

RawLUX was built to capture **50 MP JPEGs with true-to-life colors, natural lighting and less noise** straight out of the camera.

Exposure and color are pre-calibrated for the OPPO Find X9 Ultra. P mode, LK-R and 50 MP reconstruction are selected by default. Just open the app and shoot. No config file needed.

[Download RawLUX R1.0 for ARM64](https://github.com/koboltzz/RawLUX/releases/download/R1.0/RawLUX-R1.0-arm64-v8a.apk) · [Release and checksums](https://github.com/koboltzz/RawLUX/releases/tag/R1.0) · [Changelog](CHANGELOG.md) · [Build](BUILD.md) · [Privacy](PRIVACY.md)

RawLUX is a fork of [RawLens 2.4.67](https://github.com/matthew777777/RawLens/releases/tag/2.4.67). Full credit to Matthew and the RawLens contributors for the original camera. The five original device profiles and lens discovery remain available on other phones. Lens access and output sizes depend on hardware and firmware.

## Six frames by default

RawLUX captures **six RAW frames** by default. Adaptive denoising aims to match the image quality of a **16-frame RawLens burst**.

| Burst setting | RawLens 2.4.67 | RawLUX R1.0 |
| --- | ---: | ---: |
| Default frame count | 16 | 6 |
| Example RAW input data at 4096 × 3072, 16 bits per pixel | 384 MiB | 144 MiB |

The figures cover the input pixels alone. A 50 MP merge still has to align the frames, reconstruct the full image and encode the JPEG. Speed, memory use and image quality depend on the scene and device.

## Six vs. six at 50 MP

Both apps processed the same six RAW frames in a synthetic high-ISO test. Results on a phone may vary.

| What changed in RawLUX R1.0 | Compared with RawLens 2.4.67 |
| --- | --- |
| Native LK-R merge time | 22.6% shorter with three workers vs. two |
| Processing time including JPEG encoding | 21.6% shorter |
| Color noise in two dark patches | 59% and 65% lower |
| Brightness noise in the same patches | 22% and 28% lower |
| Contrast of two line patterns | 0.3% lower on the wider lines and 3.4% lower on the finer lines |
| JPEG file size | 12.1% smaller on this chart |

[See the synthetic test setup and full results](docs/six-frame-comparison.md).

## What changes when you shoot

- **Cleaner color in low light.** After the merge, ISO-aware JPEG denoising targets fine colored specks and larger blotches in dark areas. Separate controls let you smooth brightness noise, sharpen edges selectively and clean up color along the outer border.
- **Matched exposure across lenses.** On the Find X9 Ultra, the 0.6×, 1×, 3× and 10× profiles are calibrated to keep brightness consistent as you switch lenses. [See the lens profiles](#find-x9-ultra-lens-profiles).
- **Software stabilization at 10×.** In handheld tests on the Find X9 Ultra, the 10× telephoto produced sharp shots at 1/16 s. LK-R aligns the frames before merging. The 1×, 3× and 10× profiles request that the camera turn off optical stabilization.
- **Adaptive LK-R denoising.** RawLUX checks for blur and frames that differ too much from the rest of the burst. At 2×, it bases the extra noise reduction on how many frames survive. Short bursts get more help in flat areas. Longer bursts get progressively less.
- **Up to eight queued photos.** RawLens can be limited to one burst when memory is tight. RawLUX can stage waiting RAWs on disk. A new capture gets priority between merge tiles. With enough memory and storage, you can queue eight six-frame shots, four 12-frame shots or three 16-frame shots.
- **Live processing progress.** Both the viewfinder and Android notification show the current photo’s percentage, the overall queue percentage and which photo is processing out of the total. The LK-R tile counts unfinished photos, including the one in progress. [Read the progress display](#read-the-progress-display).
- **Battery saver.** Under **Settings → Merge**, turn it on for one LK-R worker, short pauses between tiles and a single JPEG filter thread. The tradeoff for a lower processing load is a longer wait. The app can compare median merge times after three comparable individual shots per setting. Actual energy use depends on the device.
- **Parallel processing.** With Battery saver off, short 50 MP bursts can use up to three LK-R workers. Large JPEGs can use up to four CPU threads for filtering. Optimized lens shading and parallel filters reduce work during JPEG development. The app scales back when memory is tight or the phone heats up.
- **Dynamic LK-R bracketing.** The exposure plan adapts to burst length. Keep most frames at the normal exposure, add short exposures for highlights and use a longer exposure for shadows when appropriate. Optional **Auto Highlights only** can skip the long exposure in low light.
- **Sports and pets in S.** Shutter priority starts at 1/1000 s and 12 MP with a three-frame limit. Each frame uses the selected shutter speed without bracketing. S remembers its own zoom and output size. Returning to P brings back your usual settings.
- **Recognizable filenames.** An LK-R JPEG ending in `_LK-R_R1_0_B6.jpg` identifies RawLUX R1.0 and a six-frame burst setting. [Read the filename and merge report](#read-the-filename-and-merge-report).

## Viewfinder and background processing

Use an ARM64 phone with Android 11 or later, Camera2 RAW access and Vulkan 1.1. RawLUX R1.0 installs as `app.rawlux.r1_0` alongside RawLens. Preferences are separate. Both apps can save to `DCIM/RawLens`.

1. Tap the **MP button** to switch between sensor-size output and 2× reconstruction. At 1× zoom the same 4096 × 3072 RAW stream can yield a 12.6 MP image or a reconstructed 8192 × 6144 image. SR zoom changes the available output size.
2. Hold the wide **LK-R** tile in **Merge** to open Burst. The adjacent **EV** tile shows the exposure offsets. Tap to cycle presets or hold for explanations. HDR+ remains a separate merge engine.
3. Leave **Keep source burst** off to use the extended queue. Take the next shot as soon as the shutter lights up. Open the gallery once capture finishes. Merging continues in the background. Returning to the viewfinder restores the progress display and keeps READY hidden while work is pending.
4. Open the main menu directly in **P**. Under **Exposure & metering → Program AE by lens**, switch between physical and custom lenses to adjust brightness, metering, ISO and shutter limits.

The queue accepts up to 48 RAW inputs across multiple photos. Free space, temperature, memory and Android background limits can lower capacity. The queue is temporary. Stopping the process can lose pending jobs.

## Read the progress display

With several LK-R shots in the queue, you can follow processing in the app or from the Android notification. Allow notifications to see progress outside the camera.

| Where | Example | Meaning |
| --- | --- | --- |
| Viewfinder | `3/8  64% · Queue 33%` | Two photos are done. Photo 3 of 8 is 64% processed, and five more are waiting. |
| Android notification | `Photo 3/8 · 64%   Queue 33%` | The same photo and queue percentages, plus a progress bar for the entire queue. |
| LK-R tile in Merge | `Queue 6` | Six photos remain unfinished, including the one being processed. |

Progress is estimated. During merging it follows completed image tiles. The estimate also accounts for development, JPEG processing and saving. The queue percentage weights each photo by its input frame count. Adding a shot can lower that percentage. When processing a single photo, the viewfinder shows just its percentage.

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

## Choose a bracket for the scene

These examples show a six-frame burst in P. For fresh bracketed captures, RawLUX groups the long and short exposures at the start. The merge uses a normal frame for its reference.

| Preset | Requested exposures | When to use it |
| --- | --- | --- |
| Balanced | One +2 EV, one -2 EV, four normal | Start here for everyday scenes. |
| Strong | One +2 EV, one -3 EV, four normal | Try this for a bright window in a darker room. |
| Highlights only | One -3 EV, five normal | Skip the long exposure when the camera or subject is moving. |
| Maximum | One -3 EV, one -6 EV, an optional +1.5 EV and the rest normal | For intense light sources. Very short exposures may show noise or flicker. |
| Off | Six normal | Keep LK-R active at one exposure. |

Balanced and Strong request at most one long exposure. In Balanced, Strong and Highlights only, the number of short exposures increases from one to two at 25 frames, then to three at 49. Three-frame bursts keep two normal frames and one short frame. Two-frame shots stay at normal exposure. The camera can limit actual shutter times.

Enable **Settings → Merge → Auto Highlights only** to switch eligible bracketed shots to Highlights only at ISO 1600 or higher. A brief message fades in above the shutter at capture time. The saved preset stays in place and applies again in brighter light. The separate **Auto** preset uses the zero-shutter-lag buffer to decide whether to bracket.

For action, **Merge → Less ghosting in S mode** limits the burst to three frames. Short bursts reduce the chance of double edges on moving subjects but can leave more noise. Turn the switch off to follow the selected burst length.

## Read the filename and merge report

| Example suffix | What it tells you |
| --- | --- |
| `_LK-R_R1_0_B6.jpg` | RawLUX R1.0, LK-R, six frames selected at shutter press. |
| `_LK-R_R1_0_B16.jpg` | RawLUX R1.0, LK-R, 16 frames selected at shutter press. |

The revision marker `R1_0` identifies RawLUX R1.0. `B6` records the requested burst length. A mode limit or a rejected frame can reduce the number used. For example, S can keep a six-frame setting and capture only three. Single photos carry the revision without a burst count. Offline merges use the number of source frames supplied for development.

- **Settings → Burst** shows the effective frame count, planned exposures and queue capacity. Live LK-R uses up to 30 inputs for 2× reconstruction or SR zoom and up to 59 at sensor size at 1×.
- **Merge → RawLUX · Last LK-R merge** shows received and used frames, exposure order, sensor timestamps, elapsed capture span, processing times and worker counts. The report also distinguishes the selected EV preset from an automatic switch.
- **JPEG capture details** include the requested burst, frame exposures, reference focus when reported, reconstruction scale, output scale and applied JPEG filters. The sampled highlight readings describe brightness before lens shading. They cannot establish how much texture was recovered.

## Finish the JPEG

**JPEG options** brings the finishing controls together. DNG, JPEG XL and the Ultra HDR gain map bypass these extra filters.

| Control | Default | What it does |
| --- | --- | --- |
| Chroma denoise | 100% | Scales with ISO. Targets color specks and larger blotches before encoding. |
| Luma denoise | 0% | Smooths brightness noise in flatter areas at high ISO. Higher values can soften fine texture. |
| Edge sharpening | 0% | Uses a mask to concentrate sharpening on edges and limit grain in flat areas. |
| Edge color cleanup | Off | Checks the outer border of eligible high-ISO LK-R images for colored specks without cropping. |

The sliders show their values and reset to their defaults on a double tap. LK-R base denoise is separate from JPEG finishing. Under **Photo → Advanced tone & color**, you can restore the RawLUX look or reset to the original AgX Base look.

## Viewfinder adjustments

- **Mirror symmetry in portrait.** The gallery thumbnail matches the mode dial, and the record button matches the MP button. The two gaps on each side mirror each other across the shutter, including on narrower screens.
- **Aligned controls.** The outer edges of the lens and exposure rows line up. The EV button sits level with the LK-R tile.
- **Focus and metering.** Focus and metering information stays on a separate line below the processing status.

## Source and credits

RawLUX builds on [RawLens by matthew777777](https://github.com/matthew777777/RawLens/tree/eeceb22dd2711987f4add65ef036a5b52c975c85) and its contributors. The RawLUX distribution uses GPL-3.0 with AGPL-3.0 terms for the RapidRAW-derived code. Individual components retain their own licenses. See [LICENSE](LICENSE), [third-party notices](NOTICE.md), [license texts](LICENSES) and [the source map](BUILD.md).

When reporting a problem, include the phone, firmware, lens, mode, burst length and a description of what happened. Check location metadata before sharing photos.
