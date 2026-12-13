#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# No ref writes. A preflight may run before tagging. Publication requires the
# immutable intended version and the reviewed main tip to coincide, every time.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${VERSION:?missing tag}" "${RELEASE_SHA:?missing source}" "${PUBLISH:?missing mode}"
[[ "$PUBLISH" == true || "$PUBLISH" == false ]] || exit 2
[[ "$RELEASE_SHA" =~ ^[0-9a-f]{40}$ ]] || exit 2
python3 tools/release/check_candidate.py --tag "$VERSION"
if [[ "$(git rev-parse HEAD)" != "$RELEASE_SHA" || "$RELEASE_SHA" != "${GITHUB_SHA:?}" ]]; then
  echo "::error::Dispatch and checkout must identify the same reviewed commit."
  exit 1
fi
tag="refs/tags/$VERSION"
refs="$(git ls-remote origin refs/heads/main "$tag" "$tag^{}")"
main="$(awk '$2=="refs/heads/main" {print $1}' <<<"$refs")"
raw="$(awk -v ref="$tag" '$2==ref {print $1}' <<<"$refs")"
peeled="$(awk -v ref="$tag^{}" '$2==ref {print $1}' <<<"$refs")"
if [[ "$main" != "$RELEASE_SHA" ]]; then
  echo "::error::The main branch has moved. Review it and start a new run."
  exit 1
fi
if [[ -z "$raw" && "$PUBLISH" == false ]]; then
  echo "Preflight only: tag not yet created."
elif [[ -z "$raw" || "${peeled:-$raw}" != "$RELEASE_SHA" ]]; then
  echo "::error::The exact release tag must exist and resolve to the reviewed commit."
  exit 1
fi
