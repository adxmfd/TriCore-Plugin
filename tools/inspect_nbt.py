#!/usr/bin/env python3
"""Minimal Minecraft structure-NBT inspector: prints size, palette, and the 4 wall planes as ASCII
so a doorway opening and its Y elevation can be read directly. Read-only; no deps beyond stdlib."""
import gzip
import struct
import sys

TAG_END, TAG_BYTE, TAG_SHORT, TAG_INT, TAG_LONG, TAG_FLOAT, TAG_DOUBLE = 0, 1, 2, 3, 4, 5, 6
TAG_BYTE_ARRAY, TAG_STRING, TAG_LIST, TAG_COMPOUND, TAG_INT_ARRAY, TAG_LONG_ARRAY = 7, 8, 9, 10, 11, 12


class Reader:
    def __init__(self, data):
        self.d = data
        self.i = 0

    def u1(self):
        v = self.d[self.i]; self.i += 1; return v

    def i1(self):
        v = struct.unpack_from('>b', self.d, self.i)[0]; self.i += 1; return v

    def u2(self):
        v = struct.unpack_from('>H', self.d, self.i)[0]; self.i += 2; return v

    def i2(self):
        v = struct.unpack_from('>h', self.d, self.i)[0]; self.i += 2; return v

    def i4(self):
        v = struct.unpack_from('>i', self.d, self.i)[0]; self.i += 4; return v

    def i8(self):
        v = struct.unpack_from('>q', self.d, self.i)[0]; self.i += 8; return v

    def f4(self):
        v = struct.unpack_from('>f', self.d, self.i)[0]; self.i += 4; return v

    def f8(self):
        v = struct.unpack_from('>d', self.d, self.i)[0]; self.i += 8; return v

    def string(self):
        n = self.u2()
        s = self.d[self.i:self.i + n].decode('utf-8', 'replace'); self.i += n; return s

    def payload(self, tag):
        if tag == TAG_BYTE: return self.i1()
        if tag == TAG_SHORT: return self.i2()
        if tag == TAG_INT: return self.i4()
        if tag == TAG_LONG: return self.i8()
        if tag == TAG_FLOAT: return self.f4()
        if tag == TAG_DOUBLE: return self.f8()
        if tag == TAG_BYTE_ARRAY:
            n = self.i4(); v = list(self.d[self.i:self.i + n]); self.i += n; return v
        if tag == TAG_STRING: return self.string()
        if tag == TAG_LIST:
            it = self.u1(); n = self.i4(); return [self.payload(it) for _ in range(n)]
        if tag == TAG_COMPOUND:
            out = {}
            while True:
                t = self.u1()
                if t == TAG_END: break
                nm = self.string()
                out[nm] = self.payload(t)
            return out
        if tag == TAG_INT_ARRAY:
            n = self.i4(); return [self.i4() for _ in range(n)]
        if tag == TAG_LONG_ARRAY:
            n = self.i4(); return [self.i8() for _ in range(n)]
        raise ValueError('bad tag %d at %d' % (tag, self.i))

    def root(self):
        t = self.u1(); self.string(); return self.payload(t)


def load(path):
    raw = open(path, 'rb').read()
    if raw[:2] == b'\x1f\x8b':
        raw = gzip.decompress(raw)
    return Reader(raw).root()


def main(path):
    r = load(path)
    size = r['size']
    sx, sy, sz = size
    palette = r['palette']
    names = [p['Name'] for p in palette]
    print('size = %dx%dx%d  (x,y,z)' % (sx, sy, sz))
    print('palette (%d):' % len(names))
    for idx, nm in enumerate(names):
        print('  [%2d] %s' % (idx, nm))

    AIR = {'minecraft:air', 'minecraft:cave_air', 'minecraft:void_air'}
    VOID = {'minecraft:structure_void'}
    SB = {'minecraft:structure_block', 'minecraft:jigsaw'}

    def kind(state):
        nm = names[state]
        if nm in VOID: return ' '   # structure_void = "outside room"
        if nm in AIR: return '.'    # open interior
        if nm in SB: return 'S'     # a data/marker block
        return '#'                  # solid

    grid = {}
    for b in r['blocks']:
        x, y, z = b['pos']
        grid[(x, y, z)] = kind(b['state'])

    def cell(x, y, z):
        return grid.get((x, y, z), ' ')

    # Print each wall plane. For each wall, rows = Y (top→bottom), cols = the horizontal axis.
    def wall(title, coords):
        print('\n=== %s ===' % title)
        for y in range(sy - 1, -1, -1):
            row = ''.join(coords(a, y) for a in range(len(_axis(title, sx, sz))))
            print('y%2d %s' % (y, row))

    def _axis(title, sx, sz):
        return range(sx) if ('NORTH' in title or 'SOUTH' in title) else range(sz)

    print('\n(legend: # solid, . interior-air, (space) structure_void/outside, S data-block)')
    # NORTH wall z=0, cols = x
    print('\n=== NORTH wall (z=0), cols=x 0..%d ===' % (sx - 1))
    for y in range(sy - 1, -1, -1):
        print('y%2d %s' % (y, ''.join(cell(x, y, 0) for x in range(sx))))
    # SOUTH wall z=sz-1
    print('\n=== SOUTH wall (z=%d), cols=x 0..%d ===' % (sz - 1, sx - 1))
    for y in range(sy - 1, -1, -1):
        print('y%2d %s' % (y, ''.join(cell(x, y, sz - 1) for x in range(sx))))
    # WEST wall x=0, cols=z
    print('\n=== WEST wall (x=0), cols=z 0..%d ===' % (sz - 1))
    for y in range(sy - 1, -1, -1):
        print('y%2d %s' % (y, ''.join(cell(0, y, z) for z in range(sz))))
    # EAST wall x=sx-1
    print('\n=== EAST wall (x=%d), cols=z 0..%d ===' % (sx - 1, sz - 1))
    for y in range(sy - 1, -1, -1):
        print('y%2d %s' % (y, ''.join(cell(sx - 1, y, z) for z in range(sz))))

    # Floor profile: for each interior column, the lowest solid Y (to reveal the sunken floor).
    print('\n=== interior floor height map (lowest solid y per column; x rows, z cols) ===')
    for x in range(sx):
        row = ''
        for z in range(sz):
            fy = None
            for y in range(sy):
                if cell(x, y, z) == '#':
                    fy = y; break
            row += ('%2s ' % (fy if fy is not None else '--'))
        print('x%2d %s' % (x, row))


if __name__ == '__main__':
    main(sys.argv[1])
