# Native camera shutter creative preset proof

This is a small host-only witness for the real Foundation
`CameraCapturePolicy.swift`. The modal is a separate draft/preferences
editor (in the camera and the library's more menu). Film stock, creative
film EV, optional film frame format/fog/leaks are frozen at the actual
accepted shutter, by value. Sensor AE stays a separate request and does
not change the creative preset. The camera finder is the unmodified
device preview, not a fake film-rendered live feed. The receipt is
bound to the delivered source bytes' SHA, and the creative preset is
restored only after an actual verified source is decoded; an unresolved
optional creative record remains explicitly marked, not a false old
receipt or an excuse to delete the original. Old receipts still use the
prior default. Source WB/crop/manual rotation, prior edit history and
other photo-specific settings are deliberately not part of this
camera preset.

Reproduce the host policy check from the repo root (Swift 6):
```
swiftc -O platform/apple/Argentroom/CameraCapturePolicy.swift \
    qa/android/proofs/apple/apple-camera-develop/main.swift -o /tmp/camera-develop-policy
/tmp/camera-develop-policy engine/spektra-core/src/main/assets/spektra/catalog.json
```
Actual host result: 6875 complete real-catalog film/10-format-or-off/5-EV
round trips and same-shutter snapshots; 12 invalid shutter intents
rejected; old/malformed/future optional records and preference size
bound verified. Linux Swift source parsing and this Foundation policy
run are not Apple framework compilation or device testing. Actual
CameraArchiveTests and StudioAdaptiveTests verify real file transactions,
RAW identity/preview, stale receipt, unsupported creative records, camera
preset modal, relaunch and Cancel. Those require the actual configured
Apple simulator workflow. No real AVFoundation sensor/lens/RAW capture
is claimed from a simulator.
