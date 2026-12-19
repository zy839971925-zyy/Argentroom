#!/usr/bin/env bash
# The only shared cache input is an independently digest-checked official ZIP.
# Never restore ~/.gradle, dependency transformation metadata or task outputs.
set -euo pipefail
export LC_ALL=C
URL='https://services.gradle.org/distributions/gradle-9.6.1-bin.zip'
SHA='9c0f7faeeb306cb14e4279a3e084ca6b596894089a0638e68a07c945a32c9e14'
ROOT="${RUNNER_TEMP:?}/release-gradle-dist"
JAR='gradle/wrapper/gradle-wrapper.jar'
PROP='gradle/wrapper/gradle-wrapper.properties'
printf '%s  %s\n' '497c8c2a7e5031f6aa847f88104aa80a93532ec32ee17bdb8d1d2f67a194a9c7' "$JAR" | sha256sum -c -
grep -Fx 'distributionUrl=https\://services.gradle.org/distributions/gradle-9.6.1-bin.zip' "$PROP"
grep -Fx "distributionSha256Sum=$SHA" "$PROP"
mkdir -p "$ROOT"
ZIP="$ROOT/${URL##*/}"
test ! -L "$ZIP"
if [[ ! -e "$ZIP" ]]; then
    curl --proto '=https' --proto-redir '=https' --fail --location --retry 3 -o "$ZIP.part" "$URL"
    mv -- "$ZIP.part" "$ZIP"
fi
test -f "$ZIP"
printf '%s  %s\n' "$SHA" "$ZIP" | sha256sum -c -
WRAPPER_HASH="$(python3 - "$URL" <<'PY'
# Gradle PathAssembler: unsigned UTF-8 MD5 converted to base36 for directory lookup,
# not for integrity. The pinned distribution SHA-256 above authenticates the bytes.
import hashlib, sys
n = int.from_bytes(hashlib.md5(sys.argv[1].encode(), usedforsecurity=False).digest(), "big")
out = ""
while n:
    n, d = divmod(n, 36)
    out = "0123456789abcdefghijklmnopqrstuvwxyz"[d] + out
print(out or "0")
PY
)"
DIST_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/dists/gradle-9.6.1-bin/$WRAPPER_HASH"
test ! -e "$DIST_HOME/${ZIP##*/}.ok"
mkdir -p "$DIST_HOME"
cp -- "$ZIP" "$DIST_HOME/"
