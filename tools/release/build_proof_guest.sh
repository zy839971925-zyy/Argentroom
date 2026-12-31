#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Build only the Dart AOT guest: the calling release builds the sole host APK.
set -euo pipefail
cd "$(dirname "$0")/../.."
src="$PWD/lab/proof_table"
dir="${1:?absolute scratch directory}"
[[ "$dir" = /* && ! -e "$dir" ]]
mkdir -p "$dir"
# The official workflow always obtains the SDK by exact checksum. Developers can
# instead set FLUTTER to the same locally authenticated, pinned SDK.
if [[ -z "${FLUTTER:-}" ]]; then
  tarball="$dir/flutter.tar.xz"
  curl --proto '=https' --proto-redir '=https' --fail --location --retry 3 \
    https://storage.googleapis.com/flutter_infra_release/releases/stable/linux/flutter_linux_3.50.4-stable.tar.xz -o "$tarball"
  echo "42e2c5ae1fb14b1653570b17d5f7b30d11cc3fb412d03e695ef8150bb8abf468  $tarball" | sha256sum -c -
  tar -xJf "$tarball" -C "$dir"
  rm "$tarball"
  FLUTTER="$dir/flutter/bin/flutter"
fi
export FLUTTER_SUPPRESS_ANALYTICS=true DART_SUPPRESS_ANALYTICS=true CI=true
"$FLUTTER" --suppress-analytics --no-version-check --version --machine > "$dir/flutter-version.json"
python3 - "$dir/flutter-version.json" <<'PYTHON'
import json,sys
v=json.load(open(sys.argv[1]))
assert v["frameworkVersion"] == "3.50.4" and v["dartSdkVersion"] == "3.14.4",v
assert v["engineRevision"] == "9cd60c2018612c4602571f959abc20236181c996",v
PYTHON
"$FLUTTER" --suppress-analytics --no-version-check create --no-pub --template=module \
  --org app.argentroom --project-name argentroom_proof_table "$dir/guest"
cp "$src"/pubspec.yaml "$src"/pubspec.lock "$dir/guest/"
cp "$src"/lib/*.dart "$dir/guest/lib/"
cd "$dir/guest"
"$FLUTTER" --suppress-analytics --no-version-check pub get --enforce-lockfile
cmp pubspec.lock "$src/pubspec.lock"
"$FLUTTER" --suppress-analytics --no-version-check build aar --no-pub --no-debug --no-profile \
  --target-platform android-arm64 --build-number=3
cmp pubspec.lock "$src/pubspec.lock"
repo="$dir/guest/build/host/outputs/repo"
test -s "$repo/app/argentroom/argentroom_proof_table/flutter_release/3/flutter_release-3.aar"
printf 'Generated guest repo: %s\n' "$repo"
