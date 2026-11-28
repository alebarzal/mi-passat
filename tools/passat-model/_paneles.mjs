// Sondeo temporal: piezas sueltas (componentes conexas por posición) de cada material.
import { NodeIO } from '@gltf-transform/core';
import { ALL_EXTENSIONS } from '@gltf-transform/extensions';
import { writeFileSync } from 'node:fs';
const doc = await new NodeIO().registerExtensions(ALL_EXTENSIONS).read('C:/Users/Usuario/Documents/mi-passat-trabajo/mi-passat/app/src/main/assets/models/passat_b8_custom.glb');
const out = [];
for (const mesh of doc.getRoot().listMeshes()) for (const p of mesh.listPrimitives()) {
  const mat = p.getMaterial()?.getName();
  if (!/pintura|glass|chrome|negru|interior$|oglinzi|left|back|front/.test(mat ?? '')) continue;
  const pos = p.getAttribute('POSITION'), idx = p.getIndices();
  const n = pos.getCount(), key = new Map(), parent = new Int32Array(n).map((_, i) => i);
  const find = a => { while (parent[a] !== a) { parent[a] = parent[parent[a]]; a = parent[a]; } return a; };
  const uni = (a, b) => { a = find(a); b = find(b); if (a !== b) parent[a] = b; };
  const v = [];
  for (let i = 0; i < n; i++) {
    const q = pos.getElement(i, []); v.push(q);
    const k = q.map(x => Math.round(x * 2000)).join(',');
    if (key.has(k)) uni(i, key.get(k)); else key.set(k, i);
  }
  for (let t = 0; t < idx.getCount(); t += 3) { const a = idx.getScalar(t); uni(a, idx.getScalar(t + 1)); uni(a, idx.getScalar(t + 2)); }
  const comps = new Map();
  for (let t = 0; t < idx.getCount(); t += 3) {
    const r = find(idx.getScalar(t));
    const c = comps.get(r) ?? { tris: 0, min: [9, 9, 9], max: [-9, -9, -9] };
    for (let k = 0; k < 3; k++) { const q = v[idx.getScalar(t + k)]; for (let j = 0; j < 3; j++) { c.min[j] = Math.min(c.min[j], q[j]); c.max[j] = Math.max(c.max[j], q[j]); } }
    c.tris++; comps.set(r, c);
  }
  const list = [...comps.values()].filter(c => c.tris >= 20).sort((a, b) => b.tris - a.tris);
  out.push(`## ${mesh.getName()} [${mat}] piezas=${comps.size} (>=20 tris: ${list.length})`);
  for (const c of list.slice(0, 40)) out.push(`${String(c.tris).padStart(6)}  x ${c.min[0].toFixed(2)}..${c.max[0].toFixed(2)}  y ${c.min[1].toFixed(2)}..${c.max[1].toFixed(2)}  z ${c.min[2].toFixed(2)}..${c.max[2].toFixed(2)}`);
}
writeFileSync('C:/Users/Usuario/Documents/mi-passat-trabajo/paneles.txt', out.join('\n'));
