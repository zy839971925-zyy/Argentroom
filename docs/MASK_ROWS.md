# 局部调整的逐行核对 · Mask row checks

**这里测的是透明度图，不是导出整张照片。** 一张 5856 × 3909 的图有
22,891,104 个取样位置。径向蒙版的旋转角度和羽化不随该位置变化，所以在
建立或复制形状时计算。渐变向量同理。有尚未绑定这张照片的语义蒙版时，
整层保持不生效，不能因为反选而覆盖整幅照片。这个判断只在一次行调用内复用。

## Preserve the edge

[MaskExposureParityTest](https://github.com/zy839971925-zyy/Argentroom/blob/c46a07b32623fa7517e3bfe65918f20255049c1d/java/com/argentroom/app/masks/MaskExposureParityTest.kt)
uses the original per-pixel float equations as an oracle. It compares the raw
bits, not just mean opacity, including near a hard boundary. A copy with new
radii or angle must rebuild the corresponding coefficients, not inherit stale
values. The semantic case replaces the selected component between rows.
Coordinates are fractions of the image dimensions; for visible controls, see
[Editing](editing.md#local-adjustments-and-reuse).

## Repeat the comparison

Use two trusted checkouts. Build the **same** debug variant with the same
toolchain in each. Keep Gradle's ordinary Kotlin output; do not translate
the equations into a microbenchmark. This example uses the ARM64 development
setting for the app but executes Java bytecode on the host, not ARM64 code.

```sh
# In each checkout (set up the SDK as for a normal build first):
./gradlew -Pspk.abis=arm64-v8a :app:compileDebugKotlin

# From the checkout with the probe. Use the matching Kotlin stdlib JAR
# (not the sources JAR) and the project's JDK on PATH.
classes=app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes
python3 tools/quality/mask_pair.py mask-summary.json \
  --before "$old/$classes" --after "$new/$classes" --stdlib "$kotlin_stdlib"
```

[mask_pair.py](../tools/quality/mask_pair.py) compiles a single
[Java caller](../tools/quality/MaskRowProbe.java) against the first build.
Supply separate class roots and leave both trees unchanged during the probe.
It launches fresh JVMs in A, B, B, A order. Each process runs three small
warm-up rounds, hashes every little-endian float in a full frame for each
shape, then measures two more full frames of that shape **without** hashing.
The script reports the four-sample median per build and rejects a changed
checksum, unstable sample, or missing CPU clock. Test results are meaningful
only for these particular inputs and this host. Debug JIT, release R8 and
Android ART need not optimise the same way.

## Reference run

These two Linux x86-64 host runs used OpenJDK 21.0.13.1 and Kotlin
2.4.21 debug classes. The mask kernel sources match
[before](https://github.com/zy839971925-zyy/Argentroom/commit/0067417b24c1a99a50282f8fca5dbab3746a4984)
and [after](https://github.com/zy839971925-zyy/Argentroom/commit/d11e8e2d8da5d8f1f046085436c62a420db6e7e7).
The first column of timings was recorded with the development probe.
The second is a fresh run with the script above, the same compiled kernels,
and stricter class, sample and shape checks. Full alpha hashes agreed between
the two builds, both passes through ABBA, and both probes for each case.

| Shape | Initial, CPU ms | Repeat, CPU ms | Alpha SHA-256 prefix |
| --- | ---: | ---: | --- |
| axis | 321.6 → 249.8 | 376.1 → 165.4 | `8e0a512f3bfc` |
| tilt | 1098.5 → 169.1 | 862.9 → 236.0 | `937dc11e293b` |
| gradient | 248.9 → 181.5 | 283.4 → 135.4 | `95640dedf179` |
| blend | 2086.2 → 471.1 | 2145.9 → 515.5 | `984b5ae20717` |

These are **medians of thread CPU time** in each run, not deadlines or a
phone speed claim. Wall times varied under contention. For example the first
gradient comparison actually went from 299 to 307 ms of wall time while using
less thread CPU. Both clocks are recorded by the probe.

The blend uses one rotated selection, one inverted subtraction with a very
narrow feather, and a gradient. Nothing here times the image decoder,
spectral simulation, semantic model, rest of the compositor, or file writer.
For actual export timings, use the [phone protocol](RELEASE_CHECKLIST.md#measure-a-phone).
