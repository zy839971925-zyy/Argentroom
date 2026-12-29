#!/usr/bin/env bash
# Run the identical Foundation-only XCTest methods on a Linux Swift host.
# UI, ImageIO, AVFoundation and the app itself still require Apple's runtime.
set -euo pipefail
cd "$(dirname "$0")"
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
python3 - "$temp/main.swift" <<'PY'
import pathlib,re,sys
source = pathlib.Path("ArgentroomTests/StudioLayoutTests.swift").read_text()
tests = re.findall(r"^\s*func (test\w+)\(\)", source, re.MULTILINE)
assert len(tests) >= 7
calls = ",\n".join(f'("{t}", StudioLayoutTests.{t})' for t in tests)
pathlib.Path(sys.argv[1]).write_text(source.replace("@testable import Argentroom","")+
    "\nXCTMain([testCase([\n"+calls+"\n])])\n")
PY
swiftc -module-cache-path "$temp/modules" -use-ld=bfd Argentroom/StudioLayout.swift "$temp/main.swift" -o "$temp/layout"
"$temp/layout"
