# 📸 RawLUX R2.0

This started as R1.1. Thirty test builds later, the changes reach from the first viewfinder frame to the last JPEG in the queue. That felt like a good reason to call it **2.0**.

On the OPPO Find X9 Ultra, open the app and shoot in Program Mode with LK-R. The calibrated 50 MP preset now starts at **8 frames** on a fresh install. Other phones keep RawLens device profiles and lens discovery.

### Cleaner detail and more control over light

- **Auto Highlight** is on by default. In Program Mode, LK-R weighs clipping, persistent bright areas, noise and burst length before using up to one short frame at the start. Six manual EV presets remain available. Hold EV BRACKET for Exposure controls. Separate DNG brackets and sidecars live under Burst.
- **Adaptive Highlights** brings out texture in bright AgX JPEGs, including Ultra HDR. Choose AgX Base or RawLUX Calibrated for the X9 Ultra.
- **NTRL** adds the RAWR 33³ color table and nine controls for exposure, highlights, shadows, midtones, contrast, saturation, vibrance, whites and blacks.
- **Directional chroma denoise** follows edges. From ISO 3200, a 0 EV check compares aligned frames to distinguish color detail from shadow specks. Adaptive RAW protection also checks bright outliers and false color around lights.
- **Edge sharpening** follows contours and fine strokes. Fresh installs start at 15%. Set it to 0% to turn it off. Optional Local noise reduction is under Merge.
- **LK-R alignment** handles larger shifts and invalid samples more robustly. Tile checks reduce color seams in JPEG and DNG. Fast subjects can still show ghosting.

### Faster shooting and a bigger queue

- **Keep shooting** while earlier photos merge. A storage-backed queue replaces the shared eight-photo and 48-input caps. Capacity depends on storage, memory and camera buffers. Fully staged jobs can resume when the app reopens.
- **CRAW Live v2** offers lossless queue compression or Original RAW. Each job keeps its processing settings. Switch RAW Crop, MP or JPEG / JPEG + DNG / DNG between bursts during a merge.
- **Tap again** to shorten a running burst and queue a follow-up. Submitted exposures finish. A white shutter, gold progress ring, glow and adjustable haptics give immediate feedback.
- **Progress** distinguishes requested, received and used frames. The expanded notification shows version, queue and Battery saver status. Cancel pending jobs with a second tap within ten seconds. Saves already in progress finish.
- **Performance** improvements include pipelined capture, native scoring of packed RAW, faster hot-pixel checks, lower JPEG memory use and paced background work. Live metering and histogram updates recover after a burst.

### A clearer viewfinder

- **RAW preview** crops before scaling, uses more sensor detail and offers per-lens resolution choices. Focus peaking, the loupe, tap focus and face boxes line up at 1.5× and 2×. Startup recovery helps with blank previews.
- **Steady viewfinder** adds automatic 3% or 5% margins on supported rear cameras and an optional telephoto shake warning. Hold Grid to choose from 15 guides. Hold RAW Crop to check output sizes.
- **Battery saver** under General uses a lighter preview, fewer merge workers and Original RAW. Your normal choices return when you switch it off.

### Settings, backups and diagnostics

- **Live search** jumps to settings as you type. Rotating menus, clearer disabled controls, consistent ZSL Mode labels and a burst slider with +/− buttons show effective limits and the planned exposures. JPEG and JPEG XL controls are grouped together. LK-R Lab starts hidden.
- **Backup & restore** includes RAW sizes, formats, extended shutter and more photo and video options. First launch offers import guidance and What's new. An example filename ends in `_LK-R_N8_R2_0.jpg`. N8 records the requested count.
- **Debug** can compare preview power and FPS, record lens data and measure the last 100 live LK-R jobs, including frame gaps, selection, queue time and processing stages. Logging is opt-in.
- **Experimental** Gyro-assisted sharpness and Motion deblur are unfinished. Both are off by default under Debug. Steady viewfinder is separate.

### Installation and credits

RawLUX is a fork of [RawLens 2.4.67](https://github.com/matthew777777/RawLens/releases/tag/2.4.67). Full credit to Matthew and the RawLens contributors, [adityawarmanfw](https://github.com/adityawarmanfw/rawr) for RAWR and [eszdman](https://github.com/eszdman/PhotonCamera) for PhotonCamera.

Requires ARM64, Android 11 or newer, Camera2 RAW and Vulkan 1.1. Lens support and sizes vary. R2.0 installs alongside R1.0 as `app.rawlux.r2_0`. To carry over R1.0 settings, export a JSON backup there and import it in R2.0.

[APK](https://github.com/koboltzz/RawLUX/releases/download/R2.0/RawLUX-R2.0-arm64-v8a.apk) · [APK in a ZIP](https://github.com/koboltzz/RawLUX/releases/download/R2.0/RawLUX-R2.0-APK.zip) · [Corresponding source](https://github.com/koboltzz/RawLUX/releases/download/R2.0/RawLUX-R2.0-Source.zip) · [Checksums](https://github.com/koboltzz/RawLUX/releases/download/R2.0/RawLUX-R2.0-SHA256SUMS.txt)

The APK is distributed under GPL-3.0 with AGPL-3.0 terms for the RapidRAW-derived code. See [third-party notices](https://github.com/koboltzz/RawLUX/blob/R2.0/NOTICE.md).

---

# 📸 RawLUX R1.0

RawLUX was built to capture **50 MP JPEGs with true-to-life colors, natural lighting and less noise** straight out of the camera.

Exposure and color are pre-calibrated for the OPPO Find X9 Ultra. P mode, LK-R and 50 MP reconstruction are selected by default. Just open the app and shoot. No config file needed.

### Capture and image quality

- **Shorter bursts.** RawLUX defaults to six frames. Adaptive denoising aims to match the image quality of a 16-frame RawLens burst.
- **50 MP and 12 MP.** Tap the MP button to switch between 2× reconstruction and sensor-size output at 1×. The available output changes with SR zoom. Live LK-R takes up to 30 inputs at 2× or with SR zoom and up to 59 at sensor size at 1×.
- **Cleaner colors at night.** The new JPEG chroma filter targets fine colored specks and larger blotches after merging. Its strength adapts to ISO. Optional luma denoise smooths flat areas, masked sharpening concentrates on edges, and edge color cleanup treats noisy borders without cropping.
- **Six vs. six at 50 MP.** In a [synthetic test](https://github.com/koboltzz/RawLUX/blob/main/docs/six-frame-comparison.md), RawLUX cut processing time by 21.6%, color noise by 59-65% and luma noise by 22-28%. Fine-line contrast fell by 3.4%.
- **Matched exposure across lenses.** On the Find X9 Ultra, the 0.6×, 1×, 3× and 10× profiles are calibrated to keep brightness consistent as you switch lenses.
- **Software stabilization at 10×.** In handheld tests on the Find X9 Ultra, the 10× telephoto produced sharp shots at 1/16 s. The 1×, 3× and 10× profiles ask the camera to turn off optical image stabilization (OIS). LK-R compensates for hand movement by aligning the frames before merging. Movement during a single exposure can still cause blur.
- **Smarter frame selection.** LK-R checks for blur and mismatched frames. At 2×, denoising adjusts to the number of frames that make it into the merge. Short bursts get more noise reduction in flat areas. Longer bursts rely more on the captured frames.

### Faster shooting and Battery saver

- **Up to eight queued shots.** The original memory budget could limit shooting to one photo at a time. RawLUX can move waiting RAWs to temporary storage. New captures get priority between merge tiles. With enough memory and storage and source burst saving off, queue up to eight six-frame photos, four 12-frame photos or three 16-frame photos. The shared limit is 48 inputs across multiple photos.
- **Live progress in the app and notification.** Both show the current photo’s percentage, the overall queue percentage and the current photo number out of the total. For example, `3/8  64% · Queue 33%` means photo 3 is 64% processed, the full queue is 33% complete and five more photos are waiting. The LK-R tile counts all six unfinished photos, including the one in progress.
- **Background processing.** The Android notification includes a progress bar for the full queue. Open the gallery after capture and return without losing progress. READY stays hidden during a merge, and focus information stays on a separate line.
- **Performance.** By default, short 50 MP bursts can use up to three LK-R workers, and JPEG filters can use up to four CPU threads. Lens shading is optimized. The app scales back parallel work as the phone heats up or available memory falls.
- **Battery saver.** Turn this on under **Settings → Merge** for one LK-R worker, brief pauses between tiles and one JPEG filter thread. The lower processing load can mean longer waits. The app compares median merge times after three comparable individual shots with each setting.

### Exposure and motion

- **Dynamic LK-R bracketing.** Balanced (±2 EV), Strong (+2/-3 EV) and Highlights only (-3 EV) adapt the number of short exposures to the burst length. Maximum reaches -6 EV. Fresh bracketed bursts group the long and short exposures at the start. Switch bracketing off to keep merging at a single exposure. The Auto preset uses the zero-shutter-lag buffer.
- **Auto Highlights only.** Enable this option to skip the long exposure for eligible shots at ISO 1600 and above. A brief message fades in above the shutter. Your selected preset returns in brighter light.
- **Sports and pets.** Shutter priority (S) starts at 1/1000 s, 12 MP and up to three frames at the same shutter speed to reduce ghosting. S remembers its own zoom and resolution. Turn off **Less ghosting in S mode** to use the chosen burst length. Shorter bursts may leave more noise.

### Filenames, controls and profiles

- **Filenames.** In `_LK-R_R1_0_B6.jpg`, **R1_0** identifies RawLUX R1.0 and **B6** records the six frames selected at shutter press. The marker also works with other burst lengths and supported merged DNG and JPEG XL outputs.
- **Burst and merge reports.** Burst shows the effective frame count, planned exposures and queue capacity. Last LK-R merge shows received and used frames, exposure order, highlight readings, sensor timestamps, worker count and timing. JPEG details distinguish requested settings from actual capture and output scales.
- **JPEG options.** Adjust chroma denoise, luma denoise and masked sharpening separately in one menu. Optional edge color cleanup targets colored specks along the border without cropping. Double-tap a slider to reset it. You can restore the RawLUX color profile or the original RawLens look.
- **Camera controls.** Open the main menu in P. Hold LK-R to change burst length. Tap the EV tile to cycle profiles, or hold it for explanations and exposure offsets.
- **Lens profiles.** The standard lens buttons load the X9 Ultra presets. Switch lenses in **Exposure & metering → Program AE by lens** to tune metering, exposure, shutter and ISO limits. Other phones retain all five original RawLens device profiles and lens discovery.
- **Viewfinder adjustments.** In portrait, the gallery thumbnail and mode dial match in size, as do the record and MP buttons. The gaps mirror each other across the shutter. The lens and exposure bars line up, and the EV button sits level with LK-R.

### Installation and credits

R1.0 is the first public release of RawLUX, a fork of [RawLens 2.4.67](https://github.com/matthew777777/RawLens/releases/tag/2.4.67). Full credit to Matthew and the RawLens contributors for the original camera. [Read the camera guide](https://github.com/koboltzz/RawLUX#read-the-filename-and-merge-report).

Requires ARM64, Android 11 or newer, Camera2 RAW and Vulkan 1.1. Hardware access and processing speed vary by device. The APK installs as `app.rawlux.r1_0` alongside RawLens.

[APK](https://github.com/koboltzz/RawLUX/releases/download/R1.0/RawLUX-R1.0-arm64-v8a.apk) · [APK in a ZIP](https://github.com/koboltzz/RawLUX/releases/download/R1.0/RawLUX-R1.0-APK.zip) · [Corresponding source](https://github.com/koboltzz/RawLUX/releases/download/R1.0/RawLUX-R1.0-Source.zip) · [Checksums](https://github.com/koboltzz/RawLUX/releases/download/R1.0/RawLUX-R1.0-SHA256SUMS.txt)

The APK is distributed under GPL-3.0 with AGPL-3.0 terms for the RapidRAW-derived code. See [third-party notices](https://github.com/koboltzz/RawLUX/blob/R1.0/NOTICE.md).
