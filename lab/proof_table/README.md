# Proof table · 试片台

**Where:** Editor → Film → show previews of this photo → Proof table. Compare up to
four already-rendered screen proofs. Selecting a plate only inspects it; **Use this film**
is the sole edit. Back/Cancel, stale inputs and interrupted sessions do not change the
recipe. The scroll position stays with the underlying native editor. A normal build
uses a Compose dialog; an opt-in build can use this private Flutter/PrismUI Activity.

## Responsibilities and privacy

- The native `LiveContact` renderer remains the authority. No approximate Dart LUT,
  second render, full-resolution photo, persistent cache, URI, media permission, network
  request, user identifier or GPS metadata is needed for this screen.
- Explicit opt-in launch can pass at most 4 **already rendered**, <=256×256 PNGs
  (each <=300 KB, <=1.2 MB total) through an in-process channel. Frame identity and time
  never stand in for recipe identity. Component is not exported; ephemeral tokens die with
  the process and a stale reply cannot apply a stock to a new photo.
- Preview matte remains neutral, including in daylight. Chrome follows system/manual theme
  and large text. Reduced motion replaces the moving Prism rail and crossfade with static
  selection. Touching a stock is not an implicit confirmation.
- No prewarmed/global Flutter engine. Flutter is NOT enabled by default, and this Android
  experiment proves nothing about iPhone, iPad or HarmonyOS deployment.

## Build inputs

The guest uses Flutter **3.50.4** (Dart **3.14.4**).
[Linux SDK](https://storage.googleapis.com/flutter_infra_release/releases/stable/linux/flutter_linux_3.50.4-stable.tar.xz)
SHA-256: `42e2c5ae1fb14b1653570b17d5f7b30d11cc3fb412d03e695ef8150bb8abf468`.
PrismUI is pinned by full Git SHA in `pubspec.yaml`. See the repository NOTICE and the
optional target's `assets/legal/prism-ui/`. These dependencies are *not* dependencies
of a normal native build. Build a guest from these sources using Flutter's generated module
wrapper, never copy an unverified binary into a signed APK.

In a scratch module:
```sh
flutter create --no-pub --template=module --org app.argentroom --project-name argentroom_proof_table /tmp/argentroom-proof-module
cp lab/proof_table/pubspec.yaml lab/proof_table/pubspec.lock /tmp/argentroom-proof-module/
cp lab/proof_table/lib/main.dart /tmp/argentroom-proof-module/lib/
cd /tmp/argentroom-proof-module
flutter pub get --enforce-lockfile
flutter build aar --no-debug --no-profile --target-platform android-arm64
```

The module outputs a Maven repository under `build/host/outputs/repo`. For a nonshipping
host build, set `-Pspk.proofAar=/absolute/path/to/repo` and `-Pspk.proofCoordinate=<groupId>:flutter_release:1.0`
from the emitted POM, plus `-Pspk.abis=arm64-v8a`. Use a disposable host worktree to derive
optional dependency locks; do not replace the normal app's strict dependency locks. Product
release workflows ignore these experiment parameters.


The single Dart interaction suite is in the pinned QA checkout,
`qa/android/flutter/proof_table/proof_table_test.dart`. For widget verification, copy it
to the generated module's `test/` directory and run
`flutter test --no-pub test/proof_table_test.dart`. Widget-test timings are not
handset frame pacing or OEM camera evidence.
