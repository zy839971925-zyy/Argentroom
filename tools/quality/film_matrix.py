#!/usr/bin/env python3
"""Verify catalog polarity with a fresh native CPU render.

    python3 tools/quality/film_matrix.py
    python3 tools/quality/film_matrix.py --shipping --csv /tmp/film.csv
    python3 tools/quality/film_matrix.py --headroom --halo-edge
    python3 tools/quality/film_matrix.py --chart docs/images/film-contact.png
    python3 tools/quality/film_matrix.py --photo /path/to/Oia.jpg --photo /path/to/HongKong.jpg

Python 3.9+, a C++17 compiler (CXX) and the standard C++ build prerequisites.
--photo and --chart require Pillow; --chart also uses DejaVu Sans / Mono.
No network or old objects.
Optional diagnostic; not a release gate. GPL-3.0-only.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
import hashlib
import io
import json
import math
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / 'engine/spektra-core/src/main'
CPP = MAIN / 'cpp'
ASSETS = MAIN / 'assets/spektra'
CATALOG = ROOT / 'app/src/main/assets/silverphase/stock_catalog.json'
SILVER = 'ilford_multigrade_iv_rc'
# Direct scans bypass paper; the engine still accepts a valid print ID.
DEFAULT_PAPER = 'kodak_supra_endura'


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def routes():
    stocks = json.loads(CATALOG.read_text(encoding='utf-8'))['stocks']
    by_id = {s['id']: s for s in stocks}
    require(len(by_id) == len(stocks), 'Duplicate stock ID')
    require(all(re.fullmatch(r'[a-z0-9_]+', key) for key in by_id), 'Unexpected stock ID')
    films = [s for s in stocks if s['stage'] == 'filming']
    papers = [s for s in stocks if s['stage'] == 'printing']
    # The illustrated 5 x 5 sheet is a curated subset, not the product catalogue.
    # Cross-check against BOTH the wide picker and the profiles the engine loads.
    wide = json.loads((ASSETS / 'catalog.json').read_text(encoding='utf-8'))['stocks']
    disk = {p.stem for p in (ASSETS / 'profiles').glob('*.json')}
    require(set(by_id) == set(wide) == disk and films and papers, 'Stock inventories disagree')
    require(len(films) + len(papers) == len(stocks), 'Unknown stage')
    for key, stock in by_id.items():
        info = json.loads((ASSETS / 'profiles' / (key + '.json')).read_text(encoding='utf-8'))['info']
        require((key, stock['stage'], stock['channelModel'], stock['type'], stock['targetPrint']) ==
                (info['stock'], info['stage'], info['channel_model'], info['type'], info.get('target_print')),
                f'Phone/profile mismatch: {key}')
        require((wide[key]['kind'] == 'film') == (stock['stage'] == 'filming') and
                (wide[key]['group'] == 'color_reversal') == (stock['type'] == 'positive'),
                f'Wide/profile mismatch: {key}')
    silver = {s['id'] for s in papers if s['channelModel'] == 'bw'}
    require(silver == {SILVER, 'lab_umber_fibre', 'lab_print_2302'}, 'Unregistered silver paper')
    matrix, tiles = [], []
    for stock in films:
        key = stock['id']
        slide = stock['type'] == 'positive'
        bw = stock['channelModel'] == 'bw'
        group = ('color_reversal' if slide else 'black_and_white' if bw else
                 'motion_picture_negative' if stock['use'] == 'cine' else 'color_negative')
        # A silver negative has no dye layers for a color print. Color
        # film on silver paper is valid; the support itself may be warm.
        allowed = [p['id'] for p in papers if not bw or p['channelModel'] == 'bw']
        matrix.extend((key, p, 0, group) for p in allowed)
        target = (SILVER if bw else DEFAULT_PAPER) if slide else stock['targetPrint']
        require(target in allowed, f'Invalid target print for {key}')
        tile = (key, target, int(slide), group)
        if slide:
            matrix.append(tile)
        tiles.append(tile)
    expected = sum(len(silver) if s['channelModel'] == 'bw' else len(papers) for s in films)
    expected += sum(s['type'] == 'positive' for s in films)
    require(len(matrix) == len(set(matrix)) == expected, 'Missing or duplicate rendering route')
    return by_id, matrix, tiles


def compile_probe(work, jobs, shipping, target="film_check"):
    # Mirror tools/parity/run_engine_parity.sh. One fresh directory per invocation.
    require(target in ("film_check", "spectral_probe", "photo_pair", "halo_profile"), "Unknown native probe")
    units = [CPP / 'spektra.cpp', Path(__file__).with_name(target + '.cpp')]
    for folder in ('gpu', 'kernels', 'io', 'model', 'profiles', 'runtime', 'runtime/stages'):
        units.extend(sorted((CPP / folder).glob('*.cpp')))
    flags = ['-O3', '-ffast-math', '-fno-finite-math-only'] if shipping else ['-O2']
    if target == 'spectral_probe':
        flags.append('-DSPK_SPECTRAL_REFERENCE_TEST')
    cxx = os.environ.get('CXX', 'c++')
    flags += ['-std=c++17', '-pthread', '-I', CPP, '-I', ROOT / 'tools/parity']

    def build(pair):
        n, source = pair
        obj = work / f'{n}.o'
        subprocess.run([cxx, *flags, '-c', source, '-o', obj], check=True)
        return obj

    with ThreadPoolExecutor(max_workers=jobs) as pool:
        objects = list(pool.map(build, enumerate(units)))
    app = work / target
    subprocess.run([cxx, '-pthread', *objects, '-o', app], check=True)
    return app


def run_probe(app, work, items, chart=False, photo=None):
    table = work / 'routes.txt'
    table.write_text(''.join(f'{f} {p} {direct} {group}\n' for f, p, direct, group in items),
                     encoding='ascii')
    cmd = [app, ASSETS, table]
    if photo is not None:
        name, rgba = photo
        # Fast kernels can round a few channels differently with different
        # worker partitions. Pin this diagnostic, not the app or other checks.
        env = dict(os.environ, SPK_NUM_THREADS='2')
        return subprocess.run([*cmd, '--photo', name], input=rgba, check=True, env=env,
                              stdout=subprocess.PIPE).stdout.decode('ascii')
    if chart:
        cmd += [work / 'source.rgba', work]
    return subprocess.run(cmd, check=True, stdout=subprocess.PIPE, text=True).stdout


def reference_photo(jpeg):
    """No network access; accept only the two reference originals in films-and-papers."""
    references = {
        '00e369a023adfba29300d4ce9efb196f9365f6bf1bf0495bb0ecd46116109269':
            ('oia', (5856, 3909), 9),
        'c7f8836356b8057f82130dab553f8814fb026ccf1479863c6b7be8089109e281':
            ('hk', (2714, 2549), 5),
    }
    require(jpeg.is_file() and jpeg.stat().st_size <= 12 * 1024 * 1024, 'Expected a reference JPEG')
    with jpeg.open('rb') as file:
        raw = file.read(12 * 1024 * 1024 + 1)
    digest = hashlib.sha256(raw).hexdigest()
    require(digest in references, 'Unknown photo: use an unchanged Oia or Hong Kong reference JPEG')
    name, shape, box = references[digest]
    return name, shape, box, digest, raw


def check_photo(app, work, tiles, reference):
    from PIL import Image

    name, shape, box, digest, raw = reference
    with Image.open(io.BytesIO(raw)) as source:
        require(source.size == shape and source.mode == 'RGB', 'Unexpected reference JPEG layout')
        rgba = source.convert('RGBA').tobytes()
    print(f'{name} {shape[0]//box}×{shape[1]//box}: {box}×{box} complete linear boxes, SHA-256 {digest}')
    print('CPU (2 workers) · stock+paper or direct · center_weighted AE + EDR · no grain/glare')
    print('Encoded sRGB Y′ × 255, Y′ ≥245 %; EV = 800T headroom setting. Not halo size or phone evidence.')
    results = run_probe(app, work, tiles, photo=(name, rgba))
    print(results, end='')
    records = list(csv.DictReader(io.StringIO(results)))
    require(len(records) == 2 * (len(tiles) + 3), 'Incomplete paired routes or 800T controls')
    for fast in ('0', '1'):
        hashes = {r['FNV1a64_RGB8'] for r in records if r['fast'] == fast and
                  r['amount'] == '1.00' and r['EV'] == '4.00'}
        print('Fast' if fast == '1' else 'Exact', len(hashes), f'distinct rounded RGB8 outputs / {len(tiles)} routes')


def verify(output, matrix):
    rows = list(csv.DictReader(io.StringIO(output)))
    require(len(rows) == 2 * len(matrix), 'Incomplete matrix')
    largest, silver, inversions = 0.0, 0.0, 0
    for i, route in enumerate(matrix):
        film, paper, direct, group = route
        pair = rows[2 * i:2 * i + 2]
        negative = group == 'color_reversal' and not direct
        inversions += int(negative)
        for fast, row in enumerate(pair):
            key = (row['film'], row['paper'], int(row['direct']), row['group'])
            require(route == key and int(row['fast']) == fast, f'Unexpected row: {row}')
            codes = [float(row[k]) for k in ('low', 'mid', 'high')]
            require(all(math.isfinite(v) and 0 <= v <= 1 for v in codes),
                    f'Invalid tone in {film}/{paper}')
            slope = codes[2] - codes[0]
            require((slope < -0.5 if negative else slope > 0.5),
                    f'Polarity or range regression in {film}/{paper}: {slope}')
            if paper == 'lab_umber_fibre' and not direct:
                chroma = float(row['peak_chroma'])
                require(.002 < chroma < .095, f'Unexpected warm-print support: {film} {chroma}')
            if paper in (SILVER, 'lab_print_2302'):
                chroma = float(row['peak_chroma'])
                require(0 <= chroma < 0.001, f'Silver print not neutral: {film}')
                silver = max(silver, chroma)
        delta = max(abs(float(pair[0][k]) - float(pair[1][k])) for k in ('low', 'mid', 'high'))
        require(delta < 0.002, f'Exact/Fast neutral-tone drift in {film}/{paper}: {delta}')
        largest = max(largest, delta)
    slides = {f for f, _, direct, _ in matrix if direct}
    papers = {p for _, p, direct, _ in matrix if not direct}
    silver_papers = {r[1] for r in matrix if r[0] == "kodak_tri_x_400"}
    silver_slides = {f for f, p, direct, _ in matrix if direct and p in silver_papers}
    possible = len(silver_slides) * len(silver_papers) + len(slides - silver_slides) * len(papers)
    require(inversions == possible,
            'Incomplete slide-to-paper coverage')
    print(f'PASS: {len(matrix)} paths x Exact/Fast = {len(rows)} valid frames; '
          f'{inversions} intentional negative prints of slides.')
    print(f'Max three-point Y-prime difference: {largest:.7f}; '
          f'max silver-print channel spread: {silver:.7f}.')
    print('Synthetic inputs only. No full-image color, visual equivalence or phone-speed claim.')


def main():
    cli = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    cli.add_argument('--jobs', type=int, default=2, help='parallel C++ compile jobs (default 2)')
    cli.add_argument('--shipping', action='store_true', help='host -O3 fast-math stress profile instead of -O2; does not inspect the APK')
    cli.add_argument('--csv', type=Path, help='write per-pair sentinels to this file')
    cli.add_argument('--chart', type=Path, help='render the 25-stock contact sheet to this PNG')
    cli.add_argument('--headroom', action='store_true',
                     help='also check the 800T/2383 neutral plate at multiple amounts and EVs')
    cli.add_argument('--halo-edge', action='store_true',
                     help='also compare red lift around a synthetic lamp and daylight disc')
    cli.add_argument('--photo', type=Path, action='append', default=[], metavar='JPEG',
                     help='also test a local Oia or Hong Kong reference JPEG; repeat for both')
    args = cli.parse_args()
    if args.jobs < 1:
        cli.error('--jobs must be positive')
    if len(args.photo) > 2:
        cli.error('Choose at most two local reference JPEGs')
    try:
        photos = [reference_photo(path) for path in args.photo]
        require(len({item[0] for item in photos}) == len(photos), 'Duplicate reference JPEG')
    except (ValueError, OSError) as error:
        cli.error(f'--photo: {error}')
    by_id, matrix, tiles = routes()
    with tempfile.TemporaryDirectory(prefix='argentroom-film-') as directory:
        work = Path(directory)
        if args.chart:
            from film_sheet import write_target, compose, ORDER
            write_target(work)
        print('Compiling a fresh native CPU probe…', flush=True)
        app = compile_probe(work, args.jobs, args.shipping)
        print('Checking all catalog routes…', flush=True)
        output = run_probe(app, work, matrix)
        verify(output, matrix)
        if args.headroom:
            print('Checking 800T amount vs. headroom…', flush=True)
            subprocess.run([app, ASSETS, '--headroom'], check=True)
        if args.halo_edge:
            print('Checking 800T spatial response…', flush=True)
            subprocess.run([app, ASSETS, '--halo-edge'], check=True)
        for reference in photos:
            check_photo(app, work, tiles, reference)
        if args.csv:
            args.csv.write_text(output, encoding='ascii')
        if args.chart:
            sheet = [route for route in tiles if route[0] in ORDER]
            run_probe(app, work, sheet, chart=True)
            compose(work, by_id, sheet, args.chart)
            print('Wrote', args.chart)


if __name__ == '__main__':
    main()
