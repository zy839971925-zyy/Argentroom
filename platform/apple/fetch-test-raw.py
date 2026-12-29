#!/usr/bin/env python3
"""Download only exact pinned public CC0 originals into test resources, never the app."""
import hashlib
import json
import pathlib
import sys
import tempfile
import time
import urllib.request

root = pathlib.Path(__file__).resolve().parents[2]
manifest = json.loads((root / 'platform/common/tests/raw-specimens-cc0.json').read_text())['specimens']
fixtures = root / 'platform/apple/ArgentroomTests/Fixtures'
fixtures.mkdir(parents=True, exist_ok=True)
allowed = ['sony_a7iii.arw', 'iphone_xs.dng', 'iphone12pro.dng', 'om1.orf', 'om1ii.orf',
           'canon_r8.cr3', 'canon_r8_compact.cr3']
# PhotoPrism's public test corpus independently exposes the exact raw.pixls.us
# CC0 iPhone XS sample. Verified 10,290,665 bytes and the original pinned SHA.
# This is transport redundancy, not a substitute sample or a new licence.
mirrors = {
    'iphone_xs.dng': (
        'https://dl.photoprism.app/samples/Formats/Raw/DNG/Apple%20-%20iPhone%20XS%20-%2016bit%20%284_3%29.dng',
    ),
}
limit = 64 * 1024 * 1024
names = sys.argv[1:] or allowed
if len(set(names)) != len(names) or any(name not in allowed for name in names):
    raise SystemExit('Only the pinned, named CC0 fixtures may be selected')


def verified(path, digest):
    if not path.is_file() or not 0 < path.stat().st_size <= limit:
        return False
    with path.open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest() == digest


for name in names:
    record = next(r for r in manifest if r['name'] == name)
    if record['licence'] != 'CC0-1.0' or not record['url'].startswith('https://raw.pixls.us/'):
        raise SystemExit('Unpinned or non-CC0 original rejected')
    out = fixtures / name
    if verified(out, record['sha256']):
        print(f"Verified cached {name}: {out.stat().st_size} bytes {record['sha256']}")
        continue
    # A corrupted cache must never reach the test bundle.
    out.unlink(missing_ok=True)
    sources = (*mirrors.get(name, ()), record['url'])
    errors = []
    for attempt in range(2):
        for url in sources:
            temp = None
            try:
                with tempfile.NamedTemporaryFile(dir=fixtures, delete=False) as output:
                    temp = pathlib.Path(output.name)
                    with urllib.request.urlopen(url, timeout=40) as response:
                        total = 0
                        while block := response.read(1 << 20):
                            total += len(block)
                            if total > limit:
                                raise ValueError('RAW specimen exceeds size limit')
                            output.write(block)
                if not verified(temp, record['sha256']):
                    raise ValueError('RAW specimen SHA-256 mismatch')
                temp.replace(out)
                print(f"Verified {name}: {out.stat().st_size} bytes {record['sha256']} from {url}")
                break
            except (OSError, ValueError) as error:
                errors.append(f'{url}: {error}')
                print(f"Fixture transport failed: {errors[-1]}", file=sys.stderr, flush=True)
            finally:
                if temp is not None:
                    temp.unlink(missing_ok=True)
        if verified(out, record['sha256']):
            break
        if attempt == 0:
            time.sleep(2)
    if not verified(out, record['sha256']):
        raise SystemExit(f'Exact CC0 fixture {name} unavailable; no substitute was accepted')
