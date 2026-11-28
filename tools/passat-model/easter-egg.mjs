// Easter egg: un Mudkip de peluche sentado en el maletero. Solo se ve al abrir el maletero.
//
//   node tools/passat-model/easter-egg.mjs
//
// Toma assets/mudkip.glb ("Mudkip" de nguyenlouis32, CC BY 4.0,
// https://sketchfab.com/3d-models/mudkip-c42ac43343da4bb78bde122675228c83), lo deja estático (aplica el
// esqueleto en su pose de reposo y lo quita), lo escala a tamaño de peluche, le da acabado de tela y
// lo mete en passat_b8_custom.glb como el nodo "peluche_mudkip" (si ya estaba, lo sustituye).
// import.mjs también lo llama al importar el coche.

import { NodeIO } from '@gltf-transform/core';
import { ALL_EXTENSIONS } from '@gltf-transform/extensions';
import { prune } from '@gltf-transform/functions';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
export const PLUSH_NODE = 'peluche_mudkip';

/** Alto del peluche (m) y dónde se sienta: suelo del maletero (y = 0,5), lado izquierdo, mirando atrás. */
const HEIGHT = 0.3;
const SEAT = [-1.98, 0.5, -0.3];
/** Giro alrededor de Y (grados): su frente (+Z) pasa a mirar hacia atrás (-X), algo hacia el centro. */
const YAW = -75;

// --- Matrices 4×4 column-major ---------------------------------------------------------------------
const mul = (a, b) => {
  const o = new Array(16).fill(0);
  for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) for (let k = 0; k < 4; k++) o[c * 4 + r] += a[k * 4 + r] * b[c * 4 + k];
  return o;
};
const apply = (m, [x, y, z], w = 1) => [0, 1, 2].map(r => m[r] * x + m[4 + r] * y + m[8 + r] * z + m[12 + r] * w);

/** Lee el Mudkip y devuelve sus primitivos ya posados: [{ material, P, N, UV, idx }]. */
async function loadPlush(io) {
  const src = await io.read(resolve(here, 'assets/mudkip.glb'));
  const out = [];
  for (const node of src.getRoot().listNodes()) {
    const mesh = node.getMesh();
    if (!mesh) continue;
    const skin = node.getSkin();
    const joints = skin?.listJoints() ?? [];
    const ibm = skin?.getInverseBindMatrices();
    // Matriz de cada hueso en reposo: mundo(hueso) × inversa de bind.
    const jm = joints.map((j, i) => mul(j.getWorldMatrix(), ibm ? ibm.getElement(i, []) : [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]));
    const world = node.getWorldMatrix();
    for (const prim of mesh.listPrimitives()) {
      const pos = prim.getAttribute('POSITION'), nor = prim.getAttribute('NORMAL'), uv = prim.getAttribute('TEXCOORD_0');
      const J = prim.getAttribute('JOINTS_0'), W = prim.getAttribute('WEIGHTS_0');
      const P = [], N = [], UV = [];
      for (let i = 0; i < pos.getCount(); i++) {
        let m = world;
        if (skin && J && W) {
          const j = J.getElement(i, []), w = W.getElement(i, []);
          m = new Array(16).fill(0);
          for (let k = 0; k < 4; k++) if (w[k]) for (let e = 0; e < 16; e++) m[e] += w[k] * jm[j[k]][e];
        }
        P.push(apply(m, pos.getElement(i, [])));
        const n = apply(m, nor ? nor.getElement(i, []) : [0, 1, 0], 0), l = Math.hypot(...n) || 1;
        N.push(n.map(v => v / l));
        UV.push(uv ? uv.getElement(i, []) : [0, 0]);
      }
      const ind = prim.getIndices();
      const idx = ind ? Array.from({ length: ind.getCount() }, (_, k) => ind.getScalar(k)) : P.map((_, k) => k);
      const tex = prim.getMaterial()?.getBaseColorTexture();
      out.push({ name: prim.getMaterial()?.getName() ?? 'mudkip', image: tex?.getImage(), mime: tex?.getMimeType(), P, N, UV, idx });
    }
  }
  return out;
}

/** Quita el peluche (y lo que solo usaba él) del documento del coche. */
export function removePlush(doc) {
  for (const n of doc.getRoot().listNodes()) if (n.getName() === PLUSH_NODE) { n.getMesh()?.dispose(); n.dispose(); }
}

/** Añade el peluche a la escena del coche. acc: (type, array) => accessor del buffer del coche. */
export async function addPlush(doc, acc, io) {
  const parts = await loadPlush(io);
  // Medidas en reposo para escalar y apoyar en el suelo del maletero.
  const all = parts.flatMap(p => p.P);
  const min = [0, 1, 2].map(k => Math.min(...all.map(p => p[k]))), max = [0, 1, 2].map(k => Math.max(...all.map(p => p[k])));
  const s = HEIGHT / (max[1] - min[1]);
  const cx = (min[0] + max[0]) / 2, cz = (min[2] + max[2]) / 2;
  const a = YAW * Math.PI / 180, ca = Math.cos(a), sa = Math.sin(a);
  const place = ([x, y, z]) => {
    const lx = (x - cx) * s, ly = (y - min[1]) * s, lz = (z - cz) * s;
    return [SEAT[0] + lx * ca + lz * sa, SEAT[1] + ly, SEAT[2] - lx * sa + lz * ca];
  };
  const turn = ([x, y, z]) => [x * ca + z * sa, y, -x * sa + z * ca];

  const mesh = doc.createMesh(PLUSH_NODE);
  for (const p of parts) {
    // Tela: nada de brillo, como un peluche de felpa.
    const mat = doc.createMaterial(`peluche_${p.name}`).setMetallicFactor(0).setRoughnessFactor(1).setDoubleSided(true);
    if (p.image) mat.setBaseColorTexture(doc.createTexture(`peluche_${p.name}`).setImage(p.image).setMimeType(p.mime ?? 'image/png'));
    const prim = doc.createPrimitive().setMaterial(mat)
      .setAttribute('POSITION', acc('VEC3', new Float32Array(p.P.flatMap(place))))
      .setAttribute('NORMAL', acc('VEC3', new Float32Array(p.N.flatMap(turn))))
      .setAttribute('TEXCOORD_0', acc('VEC2', new Float32Array(p.UV.flat())))
      .setIndices(doc.createAccessor().setType('SCALAR').setArray(new Uint32Array(p.idx)).setBuffer(doc.getRoot().listBuffers()[0]));
    mesh.addPrimitive(prim);
  }
  doc.getRoot().listScenes()[0].addChild(doc.createNode(PLUSH_NODE).setMesh(mesh));
  return { scale: s, size: [0, 1, 2].map(k => (max[k] - min[k]) * s) };
}

// --- Uso directo: lo mete en el modelo ya importado --------------------------------------------------
if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const glbPath = resolve(here, '../../app/src/main/assets/models/passat_b8_custom.glb');
  const io = new NodeIO().registerExtensions(ALL_EXTENSIONS);
  const doc = await io.read(glbPath);
  const buffer = doc.getRoot().listBuffers()[0];
  const acc = (type, arr) => doc.createAccessor().setType(type).setArray(arr).setBuffer(buffer);
  removePlush(doc);
  const info = await addPlush(doc, acc, io);
  await doc.transform(prune());
  await io.write(glbPath, doc);
  console.log('Peluche en el maletero. Medidas (m):', info.size.map(v => v.toFixed(2)).join(' × '));
}
