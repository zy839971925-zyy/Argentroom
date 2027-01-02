# Truthful update download progress across a restart

The background update transport can retain a verified candidate byte
prefix for a Range request, or deliberately discard it and restart from
zero when the next server only returns a full response. A race existed
between the I/O progress and idle-timer callbacks: the old idle sample
could be delivered *after* that reset, restoring an old, larger byte
count. The old byte-count-only monotonic check then rejected new real
progress until it exceeded the old prefix.

Every emitted TransferMeter sample now owns an ordered, transfer-local
ordinal assigned at the synchronized measurement boundary. Restart
does not reset that ordinal. Thus a newer sample may legitimately have
fewer bytes, while a delayed older sample can neither roll back the
displayed rate nor resurrect the discarded prefix. The reducer is a pure
comparison of the current immutable state and sample. This follows the
[Kotlin StateFlow update contract](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.flow/update.html):
an atomic update may reevaluate its function under contention.

A second issue was that progress was previously retained only when the
dialog was visible. Opening an already-stalled background transfer
displayed its original zero-byte stage until another real network sample
arrived. The active transfer now retains only its latest small immutable
snapshot whether visible or not. Opening or refreshing the dialog shares
a short publication lock; it cannot miss the sample immediately before
opening. While hidden, samples still **do not emit app-wide UI-state
changes**. Cancelling, switching channels, or progressing to signature
verification retires that one transfer's snapshot; its callbacks cannot
resurrect it.

Known total sizes drive the indicator from the actual confirmed byte
ratio; Float conversion rounds downward if necessary, and never yields
a full bar until the final byte. The visible percentage is still derived
from byte counts. There is no new timer, disk persistence, network
request, polling or retry, and no dependency change. All previous
release URL, identity encoding, Range, immutable length, SHA-256, original
signer, app ID, version and architecture checks remain required.

Focused proof scenarios: delayed high-byte idle sample after a full
restart, a new lower byte count that arrives before its reset UI callback,
wrong asset size, stalled hidden transfer reopened without a new sample,
exact last byte of a 64 MiB file, cancellation and the existing compact
high-accessibility-text update dialog. These tests are local/fake
transport and real Compose evidence, not a promise that every Chinese
network reaches any specific mirror.
