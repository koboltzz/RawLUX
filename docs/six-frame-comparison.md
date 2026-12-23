# Six-frame 50 MP JPEG comparison

This test compares native image processing in [RawLens 2.4.67](https://github.com/matthew777777/RawLens/tree/eeceb22dd2711987f4add65ef036a5b52c975c85) and [RawLUX R1.0](https://github.com/koboltzz/RawLUX/tree/R1.0). Both paths used the same six synthetic sensor frames. The test used software Vulkan (Mesa llvmpipe, LLVM 19.1.7) on Linux. It ran the image-processing code outside Android. **There are no phone timings in this test.**

## Results

In this run RawLUX needed **21.6% less processing time** from the native merge through JPEG encoding. The merge accounted for most of the difference. RawLens used two merge workers and RawLUX used three. A phone GPU handles this workload differently from a host CPU running Vulkan in software. The speed difference on the Find X9 Ultra is still unmeasured.

In the two dark patches, RawLUX reduced **color noise by 59% and 65%** and **brightness noise by 22% and 28%**. The contrast of the two line patterns fell by **0.3% and 3.4%**, with the larger drop on the finer lines. The red-blue separation changed by less than 0.1%. The saved JPEG was 35.5 MB instead of 40.4 MB, a 12.1% reduction on this chart.

Each percentage uses RawLens as the baseline. The two noise figures correspond to two brightness levels. They are separate measurements of this chart, and real scenes can fall outside that range.

## Processing time

| Stage | RawLens 2.4.67 | RawLUX R1.0 | Change |
| --- | ---: | ---: | ---: |
| Native LK-R merge | 429.44 s | 332.50 s | -22.6% |
| Extra smoothing in flat areas | Off | 1.06 s | - |
| Shared color transform | 2.22 s | 2.30 s | +3.7% |
| Extra JPEG filters | Off | 2.94 s | - |
| JPEG encoding | 1.23 s | 0.73 s | -40.5% |
| **Total processing time** | 432.88 s | 339.53 s | -21.6% |

The total is the sum of the native merge, the additional RawLUX flat-area pass where applicable, a common color transform, JPEG filters where applicable and JPEG encoding. Each version ran once, with RawLens first. Runtime variation, cache state and worker scheduling can affect the difference. Both paths use the same encoder. The encoding times include conversion from RGBA to RGB and writing to a memory buffer. Sensor capture, Android startup, device lens shading, Ultra HDR gain-map generation, metadata, disk writes and gallery indexing were outside this timer.

The time until the shutter accepts a second burst is a separate question. RawLUX can accept another shot once the current burst has been captured and staged, subject to the queue limits. Neither shutter availability nor battery use was timed here.

## Image measurements

| Decoded JPEG | RawLens 2.4.67 | RawLUX R1.0 | Change |
| --- | ---: | ---: | ---: |
| Color noise, darker patch | 4.349 | 1.781 | -59.05% |
| Color noise, lighter patch | 4.829 | 1.676 | -65.29% |
| Brightness noise, darker patch | 3.687 | 2.871 | -22.12% |
| Brightness noise, lighter patch | 3.866 | 2.798 | -27.62% |
| Mean brightness, darker patch | 9.175 | 8.902 | -2.98% |
| Mean brightness, lighter patch | 53.170 | 53.158 | -0.02% |
| Line contrast, lower frequency | 28.033 | 27.949 | -0.30% |
| Line contrast, higher frequency | 15.299 | 14.781 | -3.39% |
| Color separation | 102.324 | 102.272 | -0.05% |
| Edge width, pixels | 1.355 | 1.391 | +2.68% |

Values are medians across 48 repeated target regions in each decoded JPEG. Each region has its own noise pattern. The regions share one six-frame burst, so this is a single scene comparison. Both noise measures decreased in all 48 regions at both brightness levels. Contrast in the finer line pattern also fell in all 48 regions.

- **Color noise** measures the spread of two channel differences in flat patches, in 8-bit JPEG levels. The calculation takes the square root of the mean of the variances of red minus green and blue minus green. A smaller value means fewer fluctuations in those color differences.
- **Brightness noise** is the standard deviation of brightness in the same regions, using 0.299 R + 0.587 G + 0.114 B.
- **Line contrast** measures the amplitudes of two known slanted sine patterns. The higher-frequency target contains finer lines. The two targets sample specific spatial frequencies. They cannot establish optical resolution or how well a camera renders hair, wood grain or other real textures.
- **Color separation** is the red-minus-blue difference between two colored fields. The edge-width check measures the 10% to 90% rise of a slanted brightness edge.

## Test conditions

| Setting | RawLens | RawLUX |
| --- | --- | --- |
| RAW inputs | Six synthetic RGGB frames | Same six frames |
| Exposure | 60 ms each, bracketing off | Same |
| Capture size | 4096 × 3072 | 4096 × 3072 |
| Reconstruction | LK-R 2×, 8192 × 6144 | LK-R 2×, 8192 × 6144 |
| Merge workers | 2 | 3 |
| LK-R denoise strength | 0.6 | 1.0 with the six-frame adaptive adjustment |
| Extra smoothing in flat regions | None | 30% |
| Chroma finishing | No RawLUX filter | 100%, including the high-ISO pass |
| Extra luma denoise, sharpening and border cleanup | None | Off |
| JPEG | SDR, quality 99, 4:4:4 | Same |

Both native host runs used a fixed reference frame, highlight recovery and matching LK-R neural weights. Both used the same color settings to isolate processing differences. The shared renderer applies white balance (1.92, 1.00, 1.61), uses a 97 × 97 × 97 lookup table from the AgX CPU reference with the RawLUX look, and encodes sRGB with the same JPEG library. The synthetic channels are treated as scene-linear ACEScg after white balance. This bypasses phone-specific calibration.

The source chart repeats a 512 × 512 target eight times across and six times down. It includes neutral patches at 0.012 and 0.045 linear brightness, two sine patterns at (0.20, 0.045) and (0.35, -0.085) cycles per input pixel, a red-blue transition and a slanted edge. The first frame stays fixed. The remaining frames have subpixel offsets up to 0.68 input pixels per axis. The generation seeds run from 4300 to 4305.

The test uses 10-bit samples with black level 64 and white level 1023. Noise variance in normalized sensor units is 0.0015 × signal + 0.000013. Each input carried an ISO 12,800 tag. The RawLUX JPEG filter used the corresponding high-ISO strength. This model is illustrative and has no calibration to a specific phone sensor.

## Comparing the apps on a phone

Set both apps to six frames, the same rear camera, 1× SR zoom, 50 MP output and JPEG quality 99 with 4:4:4 sampling. Match the color settings, exposure, focus, white balance and HDR output. Turn off bracketing for this comparison and leave Battery saver off. Use the same still scene and lighting. Include a dark, plain area and fine texture in focus.

Alternate the two apps and let each shot finish before taking the next one. After a warm-up shot in each app, compare the median of several runs. Record the time from the end of capture until the JPEG is saved separately from the time until the next shot is possible. Check that each merge used six frames and compare the same crops at 100%.

[Return to the camera guide](../README.md)
