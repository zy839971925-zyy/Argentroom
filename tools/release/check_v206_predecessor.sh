#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Read-only binding to the exact public predecessor. An unavailable, different or
# superseded release is not permission to sign against an older APK.
set -euo pipefail
cd "$(dirname "$0")/../.."
repo=zy839971925-zyy/Argentroom
test "${GITHUB_REPOSITORY:?}" = "$repo"
p=tools/release/v206-predecessor.json
tag=$(jq -er .tag "$p")
code=$(jq -er '.version_code|numbers' "$p")
commit=$(jq -er .tag_commit "$p")
sum=$(jq -er .apk_sha256 "$p")
test "$tag:$code:$commit" = "v2.0.5:54:6b6fae57b10781d9925175d6963a80483151bfbf"
test "$sum" = "1cbd0401b961d57e6fa7edec66287fbc96c9ee3b4eb094d3ee03f4db3567aef0"
refs=$(git ls-remote origin "refs/tags/$tag" "refs/tags/$tag^{}")
raw=$(awk -v t="refs/tags/$tag" '$2==t {print $1}' <<<"$refs")
peeled=$(awk -v t="refs/tags/$tag^{}" '$2==t {print $1}' <<<"$refs")
test "${peeled:-$raw}" = "$commit"
apk="Argentroom-$tag.apk"
gh api "repos/$repo/releases/latest" | jq -e --arg t "$tag" --arg a "$apk" --arg d "sha256:$sum" '
  .tag_name==$t and (.draft==false) and (.prerelease==false) and
  (.assets|length)==1 and .assets[0].name==$a and .assets[0].state=="uploaded" and
  .assets[0].size==22958949 and .assets[0].digest==$d' >/dev/null
printf 'PREVIOUS_TAG=%s\nPREVIOUS_CODE=%s\nPREVIOUS_SHA256=%s\n' "$tag" "$code" "$sum"
