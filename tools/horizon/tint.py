"""Recolour an original WorldMotion horizon without rebuilding its geometry."""
import argparse
import gzip
import io
import json
import shutil
import struct
import zipfile
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

# Material keys and directional shading of the original skyline generator.
GRASS = 0x719450
LEAVES = dict(oak=0x396627, spruce=0x34553d, birch=0x58813e, dark_oak=0x365f24,
              azalea=0x54832c, jungle=0x407320, acacia=0x577334, mangrove=0x3f622d)
FIXED = dict(spruce=0x619961, birch=0x80a755, mangrove=0x92c648, azalea=0xffffff)
SHIFTS = np.array([16, 8, 0], 'u4')


def rgb(c):
    return ((np.asarray(c, 'u4')[..., None] >> SHIFTS) & 255).astype('f4')


def packed(c):
    return np.bitwise_or.reduce(c.round().clip(0, 255).astype('u4') << SHIFTS, axis=-1)


def texture(jar, name):
    data = jar.read(f'assets/minecraft/textures/{name}.png')
    return np.asarray(Image.open(io.BytesIO(data)).convert('RGBA'))


def material(jar, name):
    pixels = texture(jar, 'block/' + name)
    return pixels[pixels[..., 3] > 0, :3].mean(0).astype('f4') / 255


def palette(jar, ids, custom, layer):
    colors = texture(jar, 'colormap/' + layer)
    result = []
    for key in ids:
        if key in custom:
            biome = custom[key]
        else:
            namespace, path = key.split(':')
            biome = json.loads(jar.read(f'data/{namespace}/worldgen/biome/{path}.json'))
        fx = biome['effects']
        if layer + '_color' in fx:
            result.append(rgb(fx[layer + '_color']))
        else:
            t = float(np.clip(np.float32(biome['temperature']), 0, 1))
            h = float(np.clip(np.float32(biome['downfall']), 0, 1)) * t
            result.append(colors[int((1-h)*255), int((1-t)*255), :3])
    return np.array(result, 'u1')


def mesh(buf):
    header, = struct.unpack_from('>i', buf)
    offset, count = 0, 1
    if header == -2:
        offset = 8 + struct.unpack_from('>i', buf, 4)[0] * 36
        count, = struct.unpack_from('>i', buf, offset)
        offset += 4
    for _ in range(count):
        n, = struct.unpack_from('>i', buf, offset)
        part = np.frombuffer(buf, dtype=[('p','>i2',(4,3)),('c','>u4')], count=n, offset=offset+4)
        offset += 4 + part.nbytes
        yield part
    if offset != len(buf):
        raise ValueError('Unexpected horizon layout')


def surface(path, low, high):
    ids = ['minecraft:plains'] + Path(str(path)+'.biomes').read_text(encoding='utf-8').splitlines()
    chunks = np.frombuffer(gzip.decompress(path.read_bytes()),
                           dtype=[('x','>i4'), ('z','>i4'), ('p','u1',(3,16,16))])
    x0, z0 = low // 16
    w, h = (high + 15) // 16 - low // 16
    x, z = chunks['x'] - x0, chunks['z'] - z0
    keep = (x >= 0) & (x < w) & (z >= 0) & (z < h)
    grid = np.zeros((3, h, 16, w, 16), 'u1')
    grid[:, z[keep], :, x[keep], :] = chunks['p'][keep]
    x, z = low % 16
    dx, dz = high - low
    return ids, grid.reshape(3, h*16, w*16)[:, z:z+dz, x:x+dx]


def blended(lut, index):
    # Match the client's two-block biome blend before averaging a distant cell.
    return cv2.blur(lut[index], (5, 5), borderType=cv2.BORDER_REPLICATE)


def terrain(t, low, ground, flags, tint, top):
    # Reuse the original height lattice, including truncated cells at the edges.
    p = t['p'].astype('i4')
    p[:, :, ::2] -= low
    step = np.bincount(p[:, 1, 0]-p[:, 0, 0]).argmax()
    h, w = (np.array(ground.shape)+step-1)//step
    x, z = p[:, :, 0], p[:, :, 2]
    heights = np.zeros((h+1, w+1), 'f4')
    heights[(z+step-1)//step, (x+step-1)//step] = p[:, :, 1]
    dz, dx = np.gradient(heights)
    shade = 1 + np.clip((dx-dz)*.31/step, -.32, .14) - .16*np.minimum(1., np.hypot(dx, dz)/step)
    def pool(a):
        return cv2.resize(a, (w, h), interpolation=cv2.INTER_AREA)
    shade = shade[:-1, :-1] * (1-.25*pool((flags >> 1).astype('f4')))
    land = t['c'] >> 24 == 0
    a, b = x[land, 0], z[land, 0]
    # Mixed shoreline cells are stored as individual one-block rows of a single material.
    row = z[land, 2]-b == 1
    c = rgb(t['c'][land])
    grass = flags & 1
    pure = pool(grass.astype('f4'))[b//step, a//step] > .99999
    for i, base in enumerate(rgb(GRASS)):
        delta = (blended(tint[:, i], ground)*top[i] - base)*grass
        # Pure grass already encodes exact shade, even near re-levelled coast vertices.
        light = np.where(pure, c[:, i]/base, shade[b//step, a//step])
        change = pool(delta)[b//step, a//step]*light
        change[row] = delta[b[row], a[row]]
        c[:, i] += change
    t['c'][land] = packed(c)


def leaves(t, low, canopy, tint, jar):
    colors, index = np.unique(t['c'] & 0xffffff, return_inverse=True)
    index = index.ravel()
    x, z = (t['p'][:, :, ::2].mean(1).astype('f4') - low).astype('i4').T
    samples = blended(tint, canopy)[z.clip(0, canopy.shape[0]-1), x.clip(0, canopy.shape[1]-1)]
    # The vegetation layer also contains wood. Only decode known leaf materials.
    for species, old in LEAVES.items():
        tex = material(jar, species + '_leaves')
        for factor in (.74, .87, 1.03, .52):
            key = packed(np.floor(rgb(old).astype('f8')*factor+.5))
            match = np.flatnonzero(colors == key)
            if not match.size:
                continue
            mask = index == match[0]
            foliage = rgb(FIXED[species]) if species in FIXED else samples[mask]
            t['c'][mask] = (5 << 24) | packed(foliage*tex*factor)


def bake(source, columns, target, jar, custom):
    buf = bytearray(gzip.decompress(source.read_bytes()))
    parts = list(mesh(buf))
    all_faces = np.concatenate(parts)
    kinds = all_faces['c'] >> 24
    floor = (kinds == 0) | (kinds == 4)
    t = all_faces[floor]
    points = t['p'][:, :, ::2]
    low = points.min((0, 1)).astype('i4')
    high = points.max((0, 1)).astype('i4')
    ids, (g, canopy, flags) = surface(columns, low, high)
    if (flags & 1).any():
        terrain(t, low, g, flags, palette(jar, ids, custom, 'grass'), material(jar, 'grass_block_top'))
    trees = all_faces[kinds == 5]
    if len(trees):
        leaves(trees, low, canopy, palette(jar, ids, custom, 'foliage'), jar)
    c = all_faces['c'].copy()
    c[floor], c[kinds == 5] = t['c'], trees['c']
    changed = c != all_faces['c']
    if changed.any():
        offset = 0
        for part in parts:
            part['c'] = c[offset:offset+len(part)]
            offset += len(part)
        target.write_bytes(gzip.compress(buf, compresslevel=6, mtime=0))
    else:
        shutil.copyfile(source, target)
    return [int((changed & (kinds == i)).sum()) for i in (0, 5)]


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ('original', 'columns', 'output', 'minecraft_jar', 'biomes_json'):
        parser.add_argument(arg, type=Path)
    args = parser.parse_args()
    if args.original.resolve() == args.output.resolve():
        parser.error('Keep the untinted source for subsequent bakes')
    with zipfile.ZipFile(args.minecraft_jar) as archive:
        stats = bake(args.original, args.columns, args.output, archive, json.loads(args.biomes_json.read_bytes()))
        print('Changed terrain and leaf faces:', *stats)
