# Camera archive process-interruption proof

A camera callback has already delivered the real file bytes, so its SHA256,
length and frozen creative intent can be recorded as a synchronized
private pending witness BEFORE source write. A pending row is explicitly
not a sealed source. Once actual source bytes and private working copy
match the recorded SHA, a pending witness may be atomically promoted in its
private directory. Source bytes are never rewritten/deleted by recovery.
A previously listed unsealed row cannot bypass a subsequent receipt; a
corrupt final receipt never falls through to older pending metadata.
Failure to stage metadata cannot prevent preservation of the actual
camera payload; that original is explicitly unsealed. No claim of
power-loss/fsync hardware behavior or actual iOS camera hardware.

Host witness uses the unmodified archive and RAW snapshot file logic with
explicit substitutions only at platform boundaries: Linux Foundation
files, OpenSSL SHA (not CryptoKit), local provider access (not Apple's
NSFileCoordinator/security scope), and an unused UTI check. Build with
Swift 6, C compiler and OpenSSL 3 development headers:
```
bash qa/android/proofs/apple/apple-camera-recovery/run-host-proof.sh iphone_xs.dng public.jpg
```
Actual public fixture bytes:
- raw.pixls.us CC0 Apple iPhone XS DNG, 10,290,665 B,
  50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6.
- public Google HDR+ dataset JPEG, 1,662,106 B,
  b115870ca7b9b9607c1b5266fea4e3f29e3cceefb9ed6833cd48bfa2ddee8137.

Actual Linux Swift executable passed source/receipt corruption,
same-size mutation, stale unsealed row, metadata storage unavailable,
and exact verified original/creative recovery. Then a *separate*
process performed the real pending write, actual original write/sync and
exited with _exit(77) immediately before final publication. A fresh process
reopened the exact immutable DNG, matched the original SHA/preset and
promoted only the same receipt. The two production Apple XCTest cases
also cover this boundary with injected publication failure and real files,
pending/final conflicts, and old receipt compatibility; actual simulator
execution remains separate. No private user photographs or binary
artifacts are part of this research source.
