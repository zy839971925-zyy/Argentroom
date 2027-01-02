#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Read-only binding to the exact public predecessor. An unavailable, different or
# superseded release is not permission to sign against an older APK.
set -euo pipefail
cd "$(dirname "$0")/../.."
repo=zy839971925-zyy/Argentroom
test "${GITHUB_REPOSITORY:?}" = "$repo"
p=tools/release/v207-predecessor.json
tag=$(jq -er .tag "$p")
code=$(jq -er '.version_code|numbers' "$p")
commit=$(jq -er .tag_commit "$p")
sum=$(jq -er .apk_sha256 "$p")
test "$tag:$code:$commit" = "v2.0.6:55:66e723666f4597ea5aa67994fdfb2a610a3271c1"
test "$sum" = "daf90aa95e8115fbae266ccc017a832065ab3f3949a224d7d38fcf3a9bc5e045"
refs=$(git ls-remote origin "refs/tags/$tag" "refs/tags/$tag^{}")
raw=$(awk -v t="refs/tags/$tag" '$2==t {print $1}' <<<"$refs")
peeled=$(awk -v t="refs/tags/$tag^{}" '$2==t {print $1}' <<<"$refs")
test "${peeled:-$raw}" = "$commit"
apk="Argentroom-$tag.apk"
gh api "repos/$repo/releases/latest" | jq -e --arg t "$tag" --arg a "$apk" --arg d "sha256:$sum" '
  .tag_name==$t and (.draft==false) and (.prerelease==false) and
  (.assets|length)==1 and .assets[0].name==$a and .assets[0].state=="uploaded" and
  .assets[0].size==38779104 and .assets[0].digest==$d' >/dev/null
printf 'PREVIOUS_TAG=%s\nPREVIOUS_CODE=%s\nPREVIOUS_SHA256=%s\n' "$tag" "$code" "$sum"
