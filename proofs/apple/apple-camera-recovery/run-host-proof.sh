#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Linux only. The actual production source is copied; explicitly replace
# only CryptoKit, Apple file coordination and the unused UTI check.
set -euo pipefail
: "${1:?public iphone_xs.dng}"
: "${2:?public JPEG}"
RAW="$(realpath "$1")"; JPEG="$(realpath "$2")"
TOOL="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$TOOL/../../../../.." && pwd)"
[[ -f "$ROOT/platform/apple/Argentroom/CameraOriginalStore.swift" ]] || { echo "Use the QA checkout pinned in the product workspace." >&2; exit 1; }
WORK="$(mktemp -d)";trap 'rm -rf "$WORK"' EXIT
python3 - "$ROOT" "$WORK" <<'PY'
from pathlib import Path
import sys,hashlib
d=Path(sys.argv[1])/'platform/apple/Argentroom';e=Path(sys.argv[2])
s=(d/'CameraOriginalStore.swift').read_text()
(e/'CameraOriginalStore.swift').write_text(s.replace('import CryptoKit\n',''))
s=(d/'RawDocument.swift').read_text().replace('import CryptoKit\n','').replace('import UniformTypeIdentifiers\n','')
a=s.index('final class ProviderFileRead');b=s.index('\nfinal class RawDocument',a)
s=s[:a]+'''final class ProviderFileRead:@unchecked Sendable{
    let source:URL
    init(_ url:URL){source=url}
    func close(){}
    func coordinated<T>(_ read:@escaping(URL)throws->T)throws->T{try read(source)}
}
'''+s[b:]
a=s.index('    static func isRaw(');b=s.index('    /// The URL returned',a)
s=s[:a]+'''    static func isRaw(_ url:URL)->Bool{extensions.contains(url.pathExtension.lowercased())}
'''+s[b:]
(e/'RawDocument.swift').write_text(s)
s=(d/'NativeRenderer.swift').read_text();a=s.index('enum StudioError');b=s.index('\n/// Immutable',a)
(e/'StudioError.swift').write_text('import Foundation\n'+s[a:b]+'\n')
for name in ('CameraOriginalStore.swift','RawDocument.swift'):
    print('original',name,hashlib.sha256((d/name).read_bytes()).hexdigest(),
          'explicit host boundary copy',hashlib.sha256((e/name).read_bytes()).hexdigest())
PY
cc -fPIC -c "$TOOL/sha.c" -o "$WORK/sha.o"
"${SWIFTC:-swiftc}" -O "$ROOT/platform/apple/Argentroom/CameraCapturePolicy.swift" "$TOOL/HostCrypto.swift" "$WORK/StudioError.swift" "$WORK/RawDocument.swift" "$WORK/CameraOriginalStore.swift" "$TOOL/main.swift" "$WORK/sha.o" -Xlinker -lcrypto -o "$WORK/actual-archive"
"$WORK/actual-archive" "$RAW" "$JPEG"
set +e
"$WORK/actual-archive" --crash "$RAW" "$WORK/crash-witness"
status="$?"
set -e
test "$status" = 77
"$WORK/actual-archive" --recover "$RAW" "$WORK/crash-witness"
