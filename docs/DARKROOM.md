# From linear RGB to a saved photograph

[Home](../README.md) · [简体中文](DARKROOM.zh-CN.md) · [Documentation](README.md) · [Build environment](EXECUTION_INDEX.md)

Follow **CineStill 800T → Kodak Vision 2383 → sRGB**. A bright sign leaves a red fringe on a dark wall. To explain that fringe, we need to know what the numbers mean at each stage and which operations can see neighbouring pixels.

## 01　Identify the input

| Source | Before simulation | Record for a comparison |
| :--- | :--- | :--- |
| Rendered image such as JPEG | Decode into a linear working representation. Camera tone rendering remains baked in | Colour profile, decoder and dimensions |
| Supported RAW / DNG | LibRaw uses camera white balance and linear 16-bit processing through an ACES intermediate into linear ProPhoto RGB | Actual dimensions, half-size decode or embedded preview |
| Android fallback for DNG | The result can be display-referred | Check the input label before grouping it with scene-linear decodes |

Linearising a JPEG cannot recover the clipped centre of a lamp. Compare the source, main preview and a matching export. A value of 255 in a small proof tells you where that proof reaches a channel limit.

[Input tests](INGRESS_CHART.md) · [RAW decoding](MAINTAINERS.md#raw-decoding) · [JNI boundary](../engine/spektra-core/src/main/cpp/spektra_jni.cpp)

## 02　From estimated light to density

Many spectra can produce the same camera RGB. The Hanatos2025 path organises estimates on a two-dimensional grid. At each location it combines 81 samples with the effective film sensitivity, from 380 to 780 nm inclusive at 5 nm intervals.

$$
T_c(i,j)=\sum_{k=0}^{80} S(i,j,380+5k)\,W_c(380+5k)
$$

Wavelengths here are in nanometres. Filters and the adaptation window affect $W_c$. For fixed conditions, each grid point can hold three responses for interpolation in place of 81 spectral samples. Two actual spectra that produced identical RGB remain indistinguishable.

**Why does the wall change?** Back reflection lets a bright area affect a nearby shadow. The 800T profile adapts Vision3 500T with different backing and halation settings; it retains the parent characteristic curves and is not an independently measured 800T C-41 response. Headroom estimates the highlight range available to the model; it does not recover missing sensor radiance. Recorded highlights can still glow at 0 EV. Set strength to zero for the control.

**What happens during development?** Characteristic curves map exposure to density. A 3 × 3 DIR matrix models inhibition within and between layers. A change in strength can affect both leaves and shadows. In the AgX reference model, a Poisson population with mean $\mu$ and independent development probability $p$ gives a developed Poisson count with mean $\mu p$. Fast grain approximates density statistics. Keep film format and output dimensions fixed and compare fluctuations and texture scale on a uniform patch.

[Exposure and highlights](../engine/spektra-core/src/main/cpp/runtime/stages/filming.cpp) · [DIR](../engine/spektra-core/src/main/cpp/model/couplers.cpp) · [Reference grain](../engine/spektra-core/src/main/cpp/model/grain.cpp) · [Fast grain](../engine/spektra-core/src/main/cpp/model/fast_grain.cpp)

## 03　Inside the Fast print and scan path

Light through the negative exposes a second material. Direct slide scans skip printing. The diagram follows [apply_print_scan_lut](../engine/spektra-core/src/main/cpp/runtime/fast_print_lut.cpp) when the Fast print tables are active.

```mermaid
flowchart TD
  A["Film density"] --> B["Tetrahedral interpolation"]
  B --> C["Log print exposure"]
  C --> D["Per-channel curve interpolation"]
  D --> E["Print density"]
  E --> F["Tetrahedral interpolation"]
  F --> G["log₂ XYZ"]
  G --> H["Per-channel exp₂ to XYZ"]
```

The first table captures enlarger light and print sensitivity. The middle step bounds the curve coordinate and linearly interpolates adjacent samples. The second table approximates the scan integral. Interpolating in log₂ space before recovering XYZ gives different results from interpolating linear XYZ directly.

When the scanner builds the table, it adds base and dye densities at each wavelength. Total density $D$ attenuates light by $10^{-D}$. An extra 0.30 density units leaves about 50.12% of the previous light at that wavelength. The viewing illuminant and standard observer functions enter the integration to XYZ. Changing paper can affect many wavelengths at once.

**Test the cache.** In one engine process, render twice with identical settings, then change print exposure. Record deltas of `print_scan_lut_builds()` and `print_scan_lut_hits()`. The key includes grid bounds, material curves, viewing spectrum, filtered light and print exposure. A previously seen setting may hit immediately. If both counters stay flat, check whether the route was active or a saved result was reused.

The function receives a density triplet per pixel and a pixel count. Halation may already be present in those densities. A colour LUT exported for another editor has no access to that image neighbourhood.

## 04　Trace a black line at the edge of a lamp

![Red codes outside the lamp. Sharpening off 98, 80, 73. Earlier 0, 77, 73. Guarded 97, 78, 73.](images/800t-rim.svg)

The [synthetic lamp test](HALATION_RIMS.md) fixes a 768 × 512 linear ProPhoto RGB canvas. Auto exposure, grain and glare are off. Back reflection and EDR are on. Pixel zero is the last lit pixel. The first unlit pixel is +1. A frame average can hide a one-pixel fault.

| Probe | Observation at +1 | Interpretation |
| :--- | :--- | :--- |
| Before scanner sharpening | Linear Y ≈ 0.03307 | The signal is still positive |
| After earlier sharpening | Red ≈ 0.07436 but Y ≈ −0.02885 | Negative green and blue contributions outweigh red |
| After EDR | Encoded red is 0 | Inspect the sharpening residual |
| With the guard | Encoded red is 97, compared with 98 without sharpening | The transition is continuous on this trace |

The guard runs after scanner sharpening and before EDR. It checks for a nearby highlight, existing red and local undershoot, then eases the sharpening residual towards zero. Linear measurements and 8-bit output codes belong to different stages.

## 05　Read a paper comparison

Use the `cinestill_800t,balanced_edr` row in [foliage.csv](data/foliage.csv). The reference is the input colour.

| Hue shift | Kodak 2383 | Fujifilm Crystal Archive Type II |
| :--- | ---: | ---: |
| Chart green, signed median | −13.01° | −3.55° |
| Chart green, median absolute | 13.01° | 4.40° |
| Chart skin, median absolute | 13.68° | 13.94° |
| 66 leaf samples, median absolute | 10.39° | 8.26° |

Taking the absolute value before the median matters. On that measure, chart green improves by 8.61° while skin shifts 0.26° further. The leaf set improves by only 2.13°. Check the subject on your own frame, particularly for portraits under trees. [Selection and validation](FILM_LAB_VALIDATION.md)

## 06　Why large frames use bands

8192 × 6144 × 3 × 4 bytes is **576 MiB**. Three simultaneous buffers of that size take 1.6875 GiB. Reuse, borders, drivers and decoders affect the actual peak.

- **Boundaries.** Each band writes core rows and reads extra rows for spatial filters. Place a slanted edge or lamp across a boundary. Hold global coordinates and random settings fixed, then difference the banded and whole-frame results. For periodic stripes, inspect margins and pyramid sampling phase.
- **Reuse.** Eligible Fast recipes share exposure and halation between bands. A tighter budget may require recomputation. Vulkan eligibility depends on device and recipe. Transfer costs matter. Exact provides a CPU reference.
- **Recovery.** On supported Fast grain paths a late device refusal can throw `RetryFastGrain`. Cancellation takes priority. The private result can be discarded and rendered again once with CPU grain so the sampler stays consistent across the frame.

[Scheduler and retry](../engine/spektra-core/src/main/cpp/spektra.cpp) · [Edge tests](PERF_EDGE_EXPORT.md) · [Crop path](FULL_WIDTH_CROP.md)

## 07　From memory to the gallery

A direct buffer views native memory. A `DataLease` keeps the allocation alive. On Android 10+ a MediaStore entry remains pending until the copy passes verification. Android 7–9 public gallery writes use a temporary file. The system document route reopens the result for verification.

Rendered 32F TIFF retains the look and selected ICC profile. Scene-linear input TIFF preserves decoded primaries, bypasses the look and carries no ICC tag. Supply the input colour space separately so the recipient can interpret those values correctly.

[Publication](MAINTAINERS.md#storage-and-publication) · [Formats and metadata](exporting.md) · [HDR handoff](OUTPUT_VERIFICATION.md)

## 08　Reproduce a result

Run from the repository root. The chart needs Python, a C++17 toolchain, Pillow and DejaVu fonts. GPU checks require Vulkan.

```bash
python3 tools/quality/film_matrix.py --chart /tmp/argentroom-contact.png
python3 tools/quality/film_matrix.py --shipping --csv /tmp/argentroom-routes.csv
bash tools/parity/run_engine_parity.sh
SPK_GPU_VALIDATE=1 bash tools/gpu_gates/run_gpu_gates.sh
```

1. **Numerical agreement.** Fix input, dimensions, materials, exposure and output transform. Disable stochastic texture first, compare the Fast and Exact error distribution, then test grain separately. Use each fixture’s tolerance. Look for `engaged=1` to confirm GPU participation.
2. **Phone latency.** Record commit, device, OS, temperature, dimensions, recipe, format and thread settings. Separate cold and warm runs. Time at least three fresh renders per group and report the median. Split read, render, encode and write. Historical figures of 16.18 s on Linux at 8K with a border and 0.487 s on a single Redmi K80 Ultra core at 512 × 384 describe different engine workloads.
3. **Physical fidelity.** A matched light source, roll, process, print and calibrated scan are still necessary. Numerical agreement and chart shifts alone cannot establish fidelity.

[Device protocol](RELEASE_CHECKLIST.md#measure-a-phone) · [Physical measurements](PRINT_MEASUREMENTS.md) · [Model sources](UPSTREAM_PARITY.md)
