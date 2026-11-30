import { readFileSync, writeFileSync } from 'node:fs';

const [source, output] = process.argv.slice(2);
if (!source || !output) throw new Error('Usage: node tools/export-classic-wheel.mjs <refined.glb> <classic_wheel.mesh>');

const glb = readFileSync(source);
const jsonSize = glb.readUInt32LE(12);
const doc = JSON.parse(glb.toString('utf8', 20, 20 + jsonSize));
const payload = 28 + jsonSize;
const [{ attributes, indices }] = doc.meshes[0].primitives;

function accessor(id, count, componentType) {
  const a = doc.accessors[id];
  const view = doc.bufferViews[a.bufferView];
  if (a.count !== count || a.componentType !== componentType || view.byteStride) {
    throw new Error('Unexpected classic wheel accessor layout');
  }
  return payload + (view.byteOffset ?? 0) + (a.byteOffset ?? 0);
}

const shapes = 68;
const quads = 18;
const triangles = 8;
const faces = quads + triangles;
const vertices = shapes * (4 * quads + 3 * triangles);
const p = accessor(attributes.POSITION, vertices, 5126);
const n = accessor(attributes.NORMAL, vertices, 5126);
const uv = accessor(attributes.TEXCOORD_0, vertices, 5126);
const index = accessor(indices, shapes * (6 * quads + 3 * triangles), 5123);
const mesh = Buffer.alloc(shapes * faces * 4 * 8 * 4);
let next = 0, read = index, first = 0;

for (let shape = 0; shape < shapes; shape++) {
  for (let face = 0; face < faces; face++) {
    const quad = face < quads;
    const expected = quad ? [0, 1, 2, 0, 2, 3] : [0, 1, 2];
    for (const offset of expected) {
      if (glb.readUInt16LE(read) !== first + offset) throw new Error('Unexpected face order in the refined model');
      read += 2;
    }
    // Minecraft uses Y down here. Reverse winding, and pad triangles for the vanilla entity QUADS pass.
    for (const offset of quad ? [0, 3, 2, 1] : [0, 2, 1, 1]) {
      const i = first + offset;
      const xyz = p + i * 12, normal = n + i * 12, coords = uv + i * 8;
      for (const value of [
        glb.readFloatLE(xyz), -glb.readFloatLE(xyz + 4), glb.readFloatLE(xyz + 8),
        glb.readFloatLE(normal), -glb.readFloatLE(normal + 4), glb.readFloatLE(normal + 8),
        glb.readFloatLE(coords), glb.readFloatLE(coords + 4)
      ]) {
        if (!Number.isFinite(value)) throw new Error('Invalid vertex in the refined model');
        mesh.writeFloatBE(value, next);
        next += 4;
      }
    }
    first += quad ? 4 : 3;
  }
}

writeFileSync(output, mesh);
