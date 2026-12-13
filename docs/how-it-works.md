# From a scene to a scan

A single colour lookup table can change hue or contrast. It cannot tell whether a bright pixel
sits beside a dark wall. To simulate halation, grain and other spatial effects, Argentroom
combines a spectral model with operations that take the surrounding image into account.

## Four stages

1. **Film.** RGB does not uniquely determine a spectrum. The engine estimates a plausible
   distribution of light and evaluates the modelled emulsion's response. Development curves
   translate exposure into density. Couplers, scatter, reflected light and grain help shape the
   result. A silver stock uses neutral channels rather than three independent colour dyes.
2. **Enlarger.** In the print route, filtered light passes through the developed film. Print
   exposure, filtration, preflash and contrast masking act here.
3. **Print.** Paper or print film has its own response. A different medium can change the look of
   the same negative. Multigrade uses a filter pack and exposure adjustment to vary contrast.
4. **Scan.** The model converts density back to a colour representation for output. In a direct
   film scan, this happens without the enlarger and paper. It is the natural path for a positive
   transparency.

## What is measured, and what is modelled?

The engine descends from Andrea Volpato's [spektrafilm](https://github.com/andreavolpato/spektrafilm)
and Akshay Sharma's [Android port](https://github.com/thetechgeekko/Spektrafilm-android).
The catalogue combines upstream data with documented adaptations. For instance, CineStill 800T
uses a Vision3 500T base with a different halation treatment. The app estimates missing highlight
headroom; it does not recover a scene's original spectrum or detail clipped out of a JPEG.

[Profile and parameter coverage](UPSTREAM_PARITY.md) · [Film catalogue](films-and-papers.md) ·
[Notices](../NOTICE.md)

## Fast, Exact and the GPU

**Fast** is used for the interactive preview and, by default, export. It can combine print and
scanner response in a lookup table, reduce the cost of spatial stages and sample noise differently.
This is not a promise of file identity with **Exact**. Switching Exact export on is useful when the
slower reference route matters more than speed.

**Vulkan** is a separate choice of execution backend. A supported operation can run on a compatible
GPU; others remain on the CPU. A driver, memory limit or unavailable feature can force a CPU path.
The presence of Vulkan on a phone does not prove that a particular stage used it.

## What the tests establish

The [host test table](../tools/parity/run_engine_parity.sh) compares selected C++ stages with
recorded reference vectors. A common exact-route tolerance is maximum absolute error of `1e-4`
and RMS error of `1e-5`; the individual fixtures define what they check. Behaviour without a
direct reference needs separate controls, such as effect on versus off or a known neutral input.
Worker-count consistency, CPU/GPU agreement, image appearance and file identity are different
questions.

Manual CI and Release exercise two compiler settings and a separate software Vulkan suite.
Those tests do not establish performance on a phone. The [measurement protocol](RELEASE_CHECKLIST.md#measure-a-phone)
requires a real device and counts fresh full-resolution renders.

[Back to the guide](README.md)
