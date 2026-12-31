#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Read-only. Pin the actual published predecessor; never downgrade to an older lookup,
# adopt a digest from the network, or mistake a queued/draft 2.0.4 for a public package.
set -euo pipefail
cd "$(dirname "$0")/../.."
repo=zy839971925-zyy/Argentroom
test "${GITHUB_REPOSITORY:?}" = "$repo"
p=tools/release/v205-predecessor.json
tag=$(jq -er '.tag' "$p")
code=$(jq -er '.version_code|numbers' "$p")
commit=$(jq -er '.tag_commit' "$p")
sum=$(jq -er '.apk_sha256' "$p")
case "$tag:$code:$commit" in
  v2.0.3:52:60afdf77e2fdbc4a22ea35a4e6e8e144f8e5192b)
    test "$sum" = d74c05ecb316206baacdc6b83140a53890a1eacfac16515d0a3069c4e1900fde ;;
  v2.0.4:53:e451baf7e88228addf429b8f8475431132105d35) ;;
  *) echo "Unexpected predecessor tag, version or source" >&2; exit 1 ;;
esac
[[ "$sum" =~ ^[0-9a-f]{64}$ ]]
# Handle both lightweight and annotated tags; compare commits, not annotated tag object IDs.
refs=$(git ls-remote origin "refs/tags/$tag" "refs/tags/$tag^{}")
raw=$(awk -v t="refs/tags/$tag" '$2==t {print $1}' <<<"$refs")
peeled=$(awk -v t="refs/tags/$tag^{}" '$2==t {print $1}' <<<"$refs")
test "${peeled:-$raw}" = "$commit"
apk="Argentroom-$tag.apk"
gh api "repos/$repo/releases/latest" | jq -e --arg t "$tag" --arg a "$apk" --arg d "sha256:$sum" '
  .tag_name==$t and (.draft==false) and (.prerelease==false) and
  (.assets|length)==1 and .assets[0].name==$a and .assets[0].state=="uploaded" and
  .assets[0].size>0 and .assets[0].digest==$d' >/dev/null
printf 'PREVIOUS_TAG=%s\nPREVIOUS_CODE=%s\nPREVIOUS_SHA256=%s\n' "$tag" "$code" "$sum"
