> **Historical performance notes only.** For the current Argentroom source package, use [RELEASE_HANDOFF.md](RELEASE_HANDOFF.md).

# HANDOFF — R6 (v1.2.0 / versionCode 23) — Fast render route

Branch `perf/r6-speed`, fast-forward from `e082b8a` (v1.1.0). Not released, not pushed.
Full report: [`docs/PERF_R6_REPORT.md`](docs/PERF_R6_REPORT.md).

## State
- Engine: `spk_params.fast_render` Fast route (fused print→scan LUT, f32 pyramid halation/DIR,
  moment-matched grain, f32 scan tail, planar f32 expose, tabulated develop+DIR). Exact route
  byte-identical to v1.1.0 on the host bench.
- App: **Fast is the default** for the editor preview (always) and for exports. Settings → Export →
  "Exact export / 精确导出（逐字节一致，较慢）" (DataStore `export_exact_route`, default off — also for
  existing installs, since the key is new) switches exports and the idle export pre-render to Exact.
  `SettingsParams.fastRender` (engine default false) → JNI → `spk_params.fast_render`.
- Caches: the route is inside `SpektraParams`, which both the export cache key and the render-payload
  key render whole → Fast/Exact never mix (`PerfR6Test`).
- A/B knobs `SPK_FAST_LUT_N` / `SPK_FAST_GRAIN_THR`: only with `-DSPK_FAST_AB_KNOBS=1` (host benches).
- Version 1.2.0 / 23, CHANGELOG entry (EN+ZH, "unreleased").
- No film/look parameter defaults changed.

## Evidence (host aarch64 sandbox, 2 cores — not Android)
- 12 MP portra_400: Exact 19.0 s (v1.1.0) / 18.0 s (R6, identical bytes) → Fast 2.06 s warm (≈ 8.7×).
- ΔE2000 Fast vs Exact (grain off): portra mean 0.007 / p99 0.055; cinestill_800t 0.050 / 0.76 (3 MP).
- 50 MP cinestill_800t/endura: Exact 133.4 s → Fast 18.3 s (7.3×; grain off 89.2 → 15.8 s, 5.6×).
  Exact output sha256 f3fec076…72a12 = R5 record (Exact route unchanged at 50 MP).
- 50 MP ΔE (grain off): mean 0.069, p99 0.99 (CineStill halos).
- Thread scaling 1→2 (12 MP): Fast 1.78×, Exact 1.57×. 8-core scaling unmeasured.
- `test_fast_route` ALL OK (golden enforced); JVM 132 tests, 0 failures (report §4).

## Build notes
- On this 7 GB host the Gradle JVM (‑Xmx3584m) plus NDK clang OOM-killed the daemon when the
  engine's native code had to rebuild. Workaround used: build the native target first with
  `ninja -j2 -C engine/spektra-core/.cxx/<RelWithDebInfo|Debug>/<hash>/arm64-v8a spektra`
  (`work/r6/ninja_native.sh`), then run the Gradle assemble (native is then up to date).
- Optimized and debug APKs are both signed with the committed public debug keystore
  (`debug.keystore`); a release needs the real key (outside the repo).

## To release
1. Device-validate: 12 MP / 50 MP Fast vs Exact export times (cold + warm), GPU on/off, memory, thermals;
   visually check CineStill halos on the Fast route.
2. Check the Vulkan export route together with `fast_render` on a device (unmeasured).
3. Sign with the release key; release notes say Fast is the new default and how to get Exact back.

## Open
See report §6.
