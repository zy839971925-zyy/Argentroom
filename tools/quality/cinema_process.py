#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Render the actual Film Lab black-and-white clocks through the host C ABI.

python3 tools/quality/cinema_process.py --shipping --csv /tmp/clocks.csv

The printed reversal should be a negative; the direct reversal must be positive.
Replaying the centre pair after all other combinations stresses profile caching.
No device, lab densitometry or physical processing claim.
"""
import argparse
import csv
import io
import math
from pathlib import Path
import tempfile

import film_matrix as matrix
from film_matrix import require

# Deliberately independent of the profile builder: these are the choices in
# the app. The middle time is stored as the canonical profile in both clocks.
FILM = 'lab_double_x'
SLIDE = 'lab_tri_x_r'
PRINT = 'lab_print_2302'
FILM_CLOCK = (240, 300, 390, 540, 720)
PRINT_CLOCK = (120, 210, 300, 420, 540)


def variants(name, clock):
    return [name if t == clock[len(clock) // 2] else f'{name}_{t}s' for t in clock]


def routes():
    films = variants(FILM, FILM_CLOCK)
    papers = variants(PRINT, PRINT_CLOCK) + [matrix.SILVER, 'lab_umber_fibre']
    keys = [FILM, *[x for x in films if x != FILM], SLIDE]
    media = [PRINT, *[x for x in papers if x != PRINT]]
    table = [(f, p, 0, 'color_reversal' if f == SLIDE else 'black_and_white')
             for f in keys for p in media]
    return [*table, (SLIDE, PRINT, 1, 'color_reversal'), table[0]]


def verify(output):
    table = routes()
    matrix.verify(output, table)
    rows = list(csv.DictReader(io.StringIO(output)))
    require(rows[:2] == rows[-2:], 'Returning to centre timing changed its output')
    values = {}
    for row in rows[:-2]:
        if row['paper'].startswith(PRINT):
            require(0 <= float(row['peak_chroma']) < .001, 'Non-neutral silver print')
        if row['film'] == SLIDE or not row['paper'].startswith(PRINT):
            continue
        slope = float(row['high']) - float(row['low'])
        require(abs(slope - float(row['slope'])) < 2e-9, 'Inconsistent native span')
        values[row['film'], row['paper'], row['fast']] = slope
    films = variants(FILM, FILM_CLOCK)
    papers = variants(PRINT, PRINT_CLOCK)
    require(len(values) == len(films) * len(papers) * 2, 'Incomplete clocks')
    gaps = []
    for fast in ('0', '1'):
        grid = [[values[f, p, fast] for p in papers] for f in films]
        for line in [*grid, *zip(*grid)]:
            gaps.extend(b - a for a, b in zip(line, line[1:]))
    require(all(math.isfinite(d) and d > .002 for d in gaps),
            'Clock failed to advance, or an unexpected tone compression occurred')
    print(f'PASS: 5 × 5 clocks; minimum adjacent Y′ span increase {min(gaps):.7f}; '
          'centre pair replay identical at nine decimal places.')


def main():
    cli = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    cli.add_argument('--shipping', action='store_true')
    cli.add_argument('--jobs', type=int, default=2)
    cli.add_argument('--probe', type=Path, help='prebuilt trusted film_check executable')
    cli.add_argument('--csv', type=Path)
    args = cli.parse_args()
    if args.jobs < 1:
        cli.error('--jobs must be positive')
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        app = args.probe.resolve() if args.probe else matrix.compile_probe(root, args.jobs, args.shipping)
        output = matrix.run_probe(app, root, routes())
        verify(output)
        if args.csv:
            args.csv.write_text(output, encoding='ascii')


if __name__ == '__main__':
    main()
