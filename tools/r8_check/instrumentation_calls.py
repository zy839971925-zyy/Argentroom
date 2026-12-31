#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Require real AndroidTest invokes of the import/export API in the minified app."""
import re
import sys
from dex_boundary import valid_signature

METHODS = {
    "Lcom/argentroom/app/render/ImagePipelineKt;": {"decodeToLinearProPhoto", "bitmapToLinearProPhoto"},
    "Lcom/argentroom/app/export/GalleryExportKt;": {"saveSimResultAsTiff", "saveSimResultAsPng16"},
}
INVOKE = re.compile(
    r"\|[0-9a-fA-F]+: invoke-static(?:/range)? \{[^}]*\}, (L[^;\s]+;)\."
    r"([^:\s]+):(\([^\s]+) // method@[0-9a-fA-F]+\s*$")


def call_requirements(lines):
    found = set()
    for line in lines:
        if 'invoke-static' not in line:
            continue
        match = INVOKE.search(line)
        if not match:
            continue
        owner, method, signature = match.groups()
        base = method.removesuffix("$default")
        if base in METHODS.get(owner, set()):
            if not valid_signature("method", signature):
                raise ValueError(f"Invalid instrumentation prototype: {owner}.{method}")
            found.add((owner, method, signature))
    present = {(owner, method.removesuffix("$default")) for owner, method, _ in found}
    expected = {(owner, name) for owner, names in METHODS.items() for name in names}
    if present != expected:
        raise ValueError("Missing actual benchmark invokes: " + ", ".join(o+"."+n for o,n in sorted(expected-present)))
    return sorted(found)


if __name__ == "__main__":
    try:
        paths = call_requirements(sys.stdin)
        print(f"Independent AndroidTest DEX: {len(paths)} distinct import/export invoke descriptors.", file=sys.stderr)
        for owner, name, sig in paths:
            print(owner, "method", name, sig, sep="\t")
    except ValueError as error:
        sys.exit(str(error))
