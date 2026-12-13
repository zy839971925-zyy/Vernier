#!/usr/bin/env python3
"""Inspect the shipping VMA1 atlas without a GPU or network.

Usage: python3 -I scripts/check_motion.py [--svg /tmp/Vernier-atlas.svg]
The optional contact sheet is a luminance reconstruction, not an app screenshot.
"""
from __future__ import annotations

import argparse
import math
import re
import struct
from pathlib import Path
from xml.sax.saxutils import escape


ROOT = Path(__file__).resolve().parents[1]
ATLAS = ROOT / 'ios/Resources/VernierMatrix.vma'


def require(ok, message):
    if not ok:
        raise ValueError(message)


def decode():
    data = ATLAS.read_bytes()
    magic, nodes, count, rate, kinds = struct.unpack_from('>4s4H', data)
    require(magic == b'VMA1' and 0 < nodes <= 1024 and count >= 4 and 0 < rate <= 120 and kinds == 12, 'bad atlas header')
    points = [struct.unpack_from('>hh', data, 12 + 4 * i) for i in range(nodes)]
    coordinates = set(points)
    require(len(coordinates) == nodes, 'duplicate nodes')
    require(all((-x, y) in coordinates for x, y in points), 'incomplete horizontal reflection')
    require(all(x*x + y*y <= 9610**2 for x, y in points), 'clipped dot coordinates')
    offset = 12 + nodes * 4
    fields = {}
    length = nodes * (count + 1)
    for _ in range(kinds):
        size, = struct.unpack_from('>H', data, offset)
        offset += 2
        name = data[offset:offset+size].decode('ascii')
        offset += size
        require(name not in fields and re.fullmatch('[A-Z_]+', name), 'duplicate or invalid glyph')
        field = data[offset:offset+length]
        require(len(field) == length, 'short atlas')
        fields[name] = field
        offset += length
        for frame in range(count + 1):
            samples = field[nodes*frame:nodes*(frame+1)]
            require(sum(value > 36 for value in samples) >= 5, f'{name} frame {frame} has no visible glyph')
    require(offset == len(data), 'trailing bytes')
    return points, fields, count, rate


def sample(field, n, count, overlap, phase):
    frame = phase + overlap
    lower = min(count - 1, int(frame))
    upper = min(count - 1, lower + 1)
    f = frame - lower
    seam = phase - (count - overlap * 2)
    k = min(1, max(0, seam / overlap))
    k = k*k*(3-2*k)
    base = max(0, int(seam))
    for i in range(n):
        a = field[(lower+1)*n+i]
        b = field[(upper+1)*n+i]
        value = a + f*(b-a)
        if seam > 0:
            c = field[(base+1)*n+i]
            d = field[(base+2)*n+i]
            value += k*(c+(d-c)*(seam-base)-value)
        yield value / 255


def write_sheet(path, points, fields, count, rate, overlap):
    out = ['<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="850" viewBox="0 0 1024 850">',
           '<rect width="100%" height="100%" fill="#0b0e12"/>',
           '<g font-family="monospace" fill="#ecf1f4">',
           '<text x="40" y="44" font-size="21">VERNIER  /  VMA1     12 STATES</text>',
           '<text x="982" y="44" text-anchor="end" font-size="14" fill="#a0adb8">ATLAS SAMPLES · NOT UI CAPTURES</text>']
    for idx, (name, field) in enumerate(fields.items()):
        x = 144 + (idx % 4)*245
        y = 176 + (idx // 4)*255
        out.append(f'<g transform="translate({x},{y})"><circle r="103" fill="#131920"/>')
        values = sample(field, len(points), count, overlap, 1.31 * rate)
        for (u,v), value in zip(points, values):
            if value <= 0.12:
                continue
            level = (min(11, int((value-0.12)*12/0.88)) + 0.5)/12
            opacity = 0.06 + 0.94 * level**1.4256
            radius = 0.0568 * 99 * (0.11 + 0.275 * level**0.8184)
            out.append(f'<circle cx="{u*.0099:.2f}" cy="{v*.0099:.2f}" r="{radius:.2f}" opacity="{opacity:.3f}"/>')
        out.append(f'<text y="126" text-anchor="middle" fill="#e6ebef" font-size="14">{escape(name)}</text></g>')
    out.append('</g></svg>')
    with path.open('x', encoding='utf-8') as output:
        output.write('\n'.join(out))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--svg', type=Path, help='new, untracked output file')
    args = parser.parse_args()
    points, fields, count, rate = decode()
    n = len(points)
    overlap = min(count // 2, max(2, int(rate * 0.66)))
    period = count - overlap
    maximum = 0
    for name, field in fields.items():
        left = sample(field, n, count, overlap, period - 0.000001 * rate)
        right = sample(field, n, count, overlap, 0)
        peak = max(abs(a-b) for a,b in zip(left, right))
        require(peak < 0.0005, f'{name} discontinuity {peak}')
        maximum = max(maximum, peak)
    print(f'VMA1: {len(fields)} glyphs x {n} points x {count} animated frames @ {rate} Hz + static poses')
    print(f'One microsecond before the loop vs the loop boundary: largest scalar difference {maximum:.8f}')
    if args.svg:
        write_sheet(args.svg, points, fields, count, rate, overlap)
        print(f'Wrote {args.svg}')


if __name__ == '__main__':
    main()
