# Common questions

## Where do I install or update?

Use [Argentroom on GitHub Releases](https://github.com/zy839971925-zyy/Argentroom/releases/latest).
Check the version and supported processor in the release notes. Download the APK, not a source
archive. Android 7.0 or newer on ARM64 is required. Official direct-distribution GitHub builds check once per cold start (disable in Settings), can download a verified update within the app, and always request Android confirmation for installation. Offline builds have no network or installer permission.

**Android says “App not installed”.** Check space, processor architecture, version and signing
source. A development build can share the same package name but use a different key. Never
uninstall as your first step: it removes local edits. Back up the work you need first.

## Can I use one image without sharing my whole gallery?

Yes. Use the system file picker. Browsing Gallery and opening the camera request separate
permissions. If access to a file expires, pick the original again. Keep it available while you
still need full-resolution exports.

## Does the app upload photos?

No. Editing, exports and the bundled skin-segmentation model work on your device without an
account or cloud editor. The official GitHub APK can query release metadata and fetch a verified
update, but it does not send photos or edits. See [Software updates](DIRECT_UPDATES.md) for
the network and installation controls. A system picker can still show cloud files from a
separate provider, and an app you choose for sharing has its own privacy policy.

Diagnostics are prepared locally. Review reports before sending them, particularly when reporting
a bug publicly. Do not share personal photos, device identifiers, precise location or private file paths.

## Which files can I open?

Common Android image formats depend on the platform decoder. Supported RAW and DNG files use
LibRaw. A camera JPEG includes the maker's processing; RAW has different starting colour,
contrast and sharpening. Availability of an original RAW and its embedded preview are separate:
a preview alone does not prove full RAW decoding.

## Why does 800T look blue in daylight?

It is tungsten-balanced. Turn on **Balance to film’s light** to adapt the scene, or choose a
daylight-balanced stock. That switch can have no visible effect with a daylight-balanced film.
It is not a general film-strength control.

## Why is there little or no glow in a daytime photo?

Halation is light spreading near bright edges, not a uniform warm overlay. Compare a bright
reflection next to a dark object, with the same exposure and print, then toggle halation.
A uniformly bright wall has little contrast to show. See [the 800T walkthrough](editing.md#what-to-try-with-800t).

## Why does one step of 800T strength brighten so much?

In **Follow film**, raising strength above zero also turns on the full **Highlight headroom**
setting. Try **1 EV** for a broad bright sky or **0 EV** for no extra light. A highlight can
still cast a halo at 0 EV. **4 EV** is the stock default, often useful on small lights at night.
The setting is independent of the strength of the reflection.

## A slide looks like a negative. Why?

Check whether the recipe prints a positive onto a negative-print medium. Try a direct film scan.
Changing a paper control while scanning the film directly will have no effect.

## Why does the preview differ from the export?

The editor uses a smaller Fast preview. Grain is scale-dependent, and the optional Exact export
route uses a different computation. Compare at the same size in a colour-managed viewer before
judging small differences. Large shifts, missing edits, seams or a stale frame deserve a report.

## How do I report a problem?

Use [Argentroom Issues](https://github.com/zy839971925-zyy/Argentroom/issues/new/choose).
Include app version, phone model, Android version, source size, selected film and paper, export
format, the last successful step and what you expected. Prefer a synthetic image that reproduces
the issue. For a private security report, follow [the reporting policy](../SECURITY.md).

[Back to the guide](README.md)
